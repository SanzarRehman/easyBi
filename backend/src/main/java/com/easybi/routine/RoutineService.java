package com.easybi.routine;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.common.AppClock;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetService;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryService;
import com.easybi.report.ReportService;
import com.easybi.report.ReportService.Visible;
import com.easybi.routine.RoutineApi.Condition;
import com.easybi.routine.RoutineApi.Frequency;
import com.easybi.routine.RoutineApi.RoutineRequest;
import com.easybi.routine.RoutineApi.RoutineView;
import com.easybi.routine.RoutineApi.RunView;
import com.easybi.routine.RoutineApi.Schedule;
import com.easybi.routine.RoutineApi.Trigger;
import com.easybi.routine.RoutineRepository.Definition;
import com.easybi.routine.RoutineRepository.RoutineRow;
import java.time.DateTimeException;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import com.easybi.subscription.DeliveryItems;
import com.easybi.subscription.DeliveryItems.Item;
import com.easybi.subscription.SubscriptionApi.ItemType;
import com.easybi.subscription.SubscriptionApi.Recipient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Routines: scheduled runs of a report with an optional alert condition. Any user who can read a report may create
 * routines on it (they run as that user, with their row and column security); routines are private to their
 * owner. At most {@code easybi.routines.max-per-user} per user.
 */
@Service
public class RoutineService {

    private static final Pattern TIME = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final RoutineRepository routines;
    private final RoutineRunner runner;
    private final ReportService reports;
    private final DatasetService datasets;
    private final QueryService queries;
    private final AuditService audit;
    private final AppClock clock;
    private final DeliveryItems items;
    private final int maxPerUser;
    private final int maxRecipients;

    public RoutineService(RoutineRepository routines, RoutineRunner runner, ReportService reports,
                          DatasetService datasets, QueryService queries, AuditService audit, AppClock clock,
                          DeliveryItems items, @Value("${easybi.routines.max-per-user:20}") int maxPerUser,
                          @Value("${easybi.routines.max-recipients:20}") int maxRecipients) {
        this.routines = routines;
        this.runner = runner;
        this.reports = reports;
        this.datasets = datasets;
        this.queries = queries;
        this.audit = audit;
        this.clock = clock;
        this.items = items;
        this.maxPerUser = maxPerUser;
        this.maxRecipients = maxRecipients;
    }

    public List<RoutineView> list(AppUser user) {
        return routines.forOwner(user.id()).stream().map(this::view).toList();
    }

    public RoutineView get(AppUser user, long id) {
        return view(owned(user, id));
    }

    public RoutineView create(AppUser user, RoutineRequest request) {
        Definition d = validate(user, request);
        if (routines.count(user.id()) >= maxPerUser) {
            throw new ApiException(HttpStatus.CONFLICT, "You can have at most " + maxPerUser + " routines");
        }
        long id = routines.insert(user.id(), d, nextRun(d));
        audit.record(user.username(), "ROUTINE_CREATED", "ROUTINE", id, details(d));
        return get(user, id);
    }

    public RoutineView update(AppUser user, long id, RoutineRequest request) {
        owned(user, id);
        Definition d = validate(user, request);
        routines.update(id, d, nextRun(d));
        audit.record(user.username(), "ROUTINE_UPDATED", "ROUTINE", id, details(d));
        return get(user, id);
    }

    public void delete(AppUser user, long id) {
        RoutineRow routine = owned(user, id);
        routines.delete(id);
        audit.record(user.username(), "ROUTINE_DELETED", "ROUTINE", id, Map.of("name", routine.name(),
                "reportId", routine.reportId()));
    }

    /** Runs the routine now (enabled or not); the schedule is unchanged. */
    public RunView runNow(AppUser user, long id) {
        return runner.run(user, owned(user, id), Trigger.MANUAL);
    }

    public List<RunView> runs(AppUser user, long id, int limit) {
        owned(user, id);
        if (limit < 1 || limit > RoutineRepository.RUNS_KEPT) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "limit must be between 1 and " + RoutineRepository.RUNS_KEPT);
        }
        return routines.runs(id, limit);
    }

    private RoutineRow owned(AppUser user, long id) {
        return routines.find(id).filter(r -> r.ownerId() == user.id())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Routine not found"));
    }

    private OffsetDateTime nextRun(Definition d) {
        if (!d.enabled()) {
            return null;
        }
        return OffsetDateTime.ofInstant(RoutineRules.next(d.frequency(), d.runAt(), d.dayOfWeek(),
                ZoneId.of(d.timezone()), clock.now()), ZoneOffset.UTC);
    }

    // ---- validation -------------------------------------------------------------------------------------------

    private Definition validate(AppUser user, RoutineRequest r) {
        if (r == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The request is not valid");
        }
        String name = r.name() == null ? "" : r.name().trim();
        if (name.isEmpty() || name.length() > 120) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A routine needs a name of at most 120 characters");
        }
        if (r.reportId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the report the routine runs (reportId)");
        }
        Visible report = reports.visible(user, r.reportId(), null);
        Schedule s = r.schedule();
        if (s == null || s.frequency() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose how often the routine runs (schedule.frequency: "
                    + "HOURLY, DAILY or WEEKLY)");
        }
        String time = s.time() == null || s.time().isBlank() ? "08:00" : s.time().trim();
        if (!TIME.matcher(time).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "schedule.time must be HH:mm (00:00 to 23:59)");
        }
        if (s.frequency() == Frequency.WEEKLY && s.dayOfWeek() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A weekly routine needs schedule.dayOfWeek");
        }
        String zone = s.timezone() == null || s.timezone().isBlank() ? clock.zone().getId() : s.timezone().trim();
        try {
            ZoneId.of(zone);
        } catch (DateTimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown time zone; use an IANA name such as "
                    + "Europe/Berlin");
        }
        Condition c = r.condition();
        if (c != null) {
            if (c.operator() == null || c.threshold() == null || c.measure() == null || c.measure().isBlank()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "A condition needs measure, operator and threshold");
            }
            List<String> measures = measures(report);
            if (!measures.contains(c.measure())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "The report has no measure '" + cap(c.measure())
                        + "'; use one of " + measures);
            }
        }
        boolean email = Boolean.TRUE.equals(r.email());
        if (email && c == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Alert emails need a condition: add one, or turn email off");
        }
        List<Long> recipients = List.of();
        if (email || r.recipientIds() != null && !r.recipientIds().isEmpty()) {
            Item item = new Item(ItemType.REPORT, r.reportId(), report.version().name(), report.report().workspaceId(),
                    report.role());
            recipients = items.checkRecipients(user, item, r.recipientIds(), maxRecipients);
        }
        return new Definition(name, r.reportId(), s.frequency(), LocalTime.parse(time), s.frequency()
                == Frequency.WEEKLY ? s.dayOfWeek() : null, zone, c == null ? null : c.measure(),
                c == null ? null : c.operator(), c == null ? null : c.threshold(), !Boolean.FALSE.equals(r.enabled()),
                email, recipients);
    }

    /** The measure column names of the report's result. */
    private List<String> measures(Visible report) {
        List<ResultColumn> columns = queries.resultColumns(datasets.load(report.version().datasetId()),
                report.version().query());
        return columns.stream().filter(col -> col.role() == FieldRole.MEASURE).map(ResultColumn::name).toList();
    }

    private static Map<String, Object> details(Definition d) {
        Map<String, Object> details = new HashMap<>();
        details.put("name", d.name());
        details.put("reportId", d.reportId());
        details.put("frequency", d.frequency().name());
        details.put("enabled", d.enabled());
        if (d.conditionOperator() != null) {
            details.put("condition", d.conditionOperator().name());
        }
        details.put("email", d.email());
        details.put("recipients", d.recipientIds().size());
        return details;
    }

    private RoutineView view(RoutineRow r) {
        List<RoutineRepository.RecipientRow> rows = routines.recipients(r.id());
        Map<Long, Boolean> hasEmail = items.haveEmail(rows.stream().map(RoutineRepository.RecipientRow::userId)
                .toList());
        List<Recipient> recipients = rows.stream().map(x -> new Recipient(x.userId(), x.username(), x.displayName(),
                hasEmail.getOrDefault(x.userId(), false))).toList();
        return new RoutineView(r.id(), r.name(), r.reportId(), r.reportName(), r.workspaceId(),
                new Schedule(r.frequency(), r.runAt().format(HH_MM), r.dayOfWeek(), r.timezone()),
                r.conditionOperator() == null ? null
                        : new Condition(r.conditionMeasure(), r.conditionOperator(), r.conditionThreshold()),
                r.enabled(), r.nextRunAt(), r.lastRunAt(), r.lastStatus(), r.consecutiveFailures(), r.createdAt(),
                r.updatedAt(), r.emailEnabled(), recipients);
    }

    private static String cap(String text) {
        return text.length() <= 60 ? text : text.substring(0, 60) + "…";
    }
}
