package com.easybi.routine;

import com.easybi.common.ApiException;
import com.easybi.feed.FeedApi.FeedType;
import com.easybi.feed.FeedApi.NewItem;
import com.easybi.feed.FeedApi.Severity;
import com.easybi.feed.FeedService;
import com.easybi.feed.InsightAnalyzer;
import com.easybi.identity.AppUser;
import com.easybi.mail.MailMessage;
import com.easybi.mail.Mailer;
import com.easybi.mail.UserEmails;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService.PlanCache;
import com.easybi.report.ReportService;
import com.easybi.routine.RoutineRepository.RecipientRow;
import com.easybi.routine.RoutineRepository.RoutineRow;
import com.easybi.subscription.DeliveryItems;
import com.easybi.subscription.PublicLinks;
import com.easybi.subscription.SubscriptionApi.ItemType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Alert emails of a routine. On every run of a routine with a condition and email delivery on, each recipient's
 * condition is checked on <b>their own</b> result of the report (their row and column security; their own last
 * value for change conditions), and those for whom it holds get an email with their own value. Nobody learns
 * anything from another person's data. Recipients who are disabled, have no address, can no longer read the report
 * or whose condition cannot be checked are skipped, and the owner is told in the feed.
 */
@Component
public class AlertMailer {

    private static final Logger log = LoggerFactory.getLogger(AlertMailer.class);

    /** What the emails of one run did; {@code note} summarises it for the run history. */
    public record Outcome(int sent, String note) {
    }

    private final RoutineRepository routines;
    private final ReportService reports;
    private final DeliveryItems items;
    private final UserEmails emails;
    private final Mailer mailer;
    private final PublicLinks links;
    private final FeedService feed;

    public AlertMailer(RoutineRepository routines, ReportService reports, DeliveryItems items, UserEmails emails,
                       Mailer mailer, PublicLinks links, FeedService feed) {
        this.routines = routines;
        this.reports = reports;
        this.items = items;
        this.emails = emails;
        this.mailer = mailer;
        this.links = links;
        this.feed = feed;
    }

    /** Checks and emails every recipient; {@code runKey} makes the owner's feed item unique to the run. */
    public Outcome deliver(AppUser owner, RoutineRow routine, String runKey) {
        List<RecipientRow> recipients = routines.recipients(routine.id());
        if (recipients.isEmpty()) {
            return new Outcome(0, "No recipients");
        }
        if (!mailer.enabled()) {
            tellOwner(owner, routine, runKey, List.of("Email is off, so " + recipients.size()
                    + (recipients.size() == 1 ? " recipient was" : " recipients were") + " not emailed"));
            return new Outcome(0, "Email is off: no SMTP server is set");
        }
        int sent = 0;
        int quiet = 0;
        List<String> skipped = new ArrayList<>();
        for (RecipientRow r : recipients) {
            String problem;
            try {
                problem = check(owner, routine, r);
            } catch (RuntimeException e) {
                log.error("Routine {} alert email for user {} failed", routine.id(), r.userId(), e);
                problem = "the email could not be prepared";
            }
            if (problem == null) {
                sent++;
            } else if (problem.isEmpty()) {
                quiet++;
            } else {
                skipped.add(r.username() + ": " + problem);
            }
        }
        if (!skipped.isEmpty()) {
            tellOwner(owner, routine, runKey, skipped);
        }
        String note = sent + " emailed" + (quiet > 0 ? ", " + quiet + " not alerted (condition not met on their data)"
                : "") + (skipped.isEmpty() ? "" : ", " + skipped.size() + " skipped: " + String.join("; ", skipped));
        return new Outcome(sent, note.length() > 1000 ? note.substring(0, 999) + "…" : note);
    }

    /** null: emailed; "": the condition does not hold on their data; else why they were skipped. */
    private String check(AppUser owner, RoutineRow routine, RecipientRow r) {
        Optional<AppUser> user = r.userId() == owner.id() ? Optional.of(owner) : items.user(r.userId());
        if (user.isEmpty()) {
            return "the account is disabled";
        }
        Optional<String> address = emails.of(r.userId());
        if (address.isEmpty()) {
            return "no email address is known";
        }
        AppUser recipient = user.get();
        ReportService.Visible visible;
        QueryResult result;
        try {
            visible = reports.visible(recipient, routine.reportId(), null);
            result = reports.run(recipient, visible, List.of(), null, false, new PlanCache(recipient));
        } catch (ApiException e) {
            return "cannot read the report";
        }
        BigDecimal value;
        try {
            value = RoutineRules.observe(result.columns(), result.rows(), result.truncated(),
                    routine.conditionMeasure());
        } catch (RoutineRules.NotEvaluable e) {
            return e.getMessage();
        }
        boolean met = RoutineRules.met(routine.conditionOperator(), routine.conditionThreshold(), value,
                r.lastValue());
        routines.recipientValue(routine.id(), r.userId(), value);
        if (!met) {
            return "";
        }
        String label = result.columns().stream().filter(c -> c.name().equals(routine.conditionMeasure()))
                .map(ResultColumn::label).findFirst().orElse(routine.conditionMeasure());
        String reportName = visible.version().name();
        String condition = RoutineRules.describe(routine.conditionOperator(), routine.conditionThreshold());
        String subject = routine.name() + ": " + label + " is " + InsightAnalyzer.format(value);
        String sentence = label + " in “" + reportName + "” is " + InsightAnalyzer.format(value)
                + (r.lastValue() == null ? "" : " (last check: " + InsightAnalyzer.format(r.lastValue()) + ")")
                + ". The alert fires on " + condition + ".";
        String why = (recipient.id() == owner.id() ? "This is your routine “" + routine.name() + "”."
                : owner.displayName() + " added you to the routine “" + routine.name() + "”.")
                + " The value is computed with your own access.";
        String link = links.item(ItemType.REPORT, routine.reportId());
        String html = "<!DOCTYPE html><html><body style=\"font-family:Segoe UI,Helvetica,Arial,sans-serif;"
                + "color:#1f1d2b\"><div style=\"max-width:640px;margin:0 auto;padding:24px\">"
                + "<div style=\"background:#6d28d9;color:#fff;padding:10px 14px;border-radius:8px 8px 0 0;"
                + "font-weight:600\">EasyBI alert</div><div style=\"border:1px solid #e6e1f5;border-top:0;"
                + "padding:16px;border-radius:0 0 8px 8px\"><p style=\"font-size:16px;margin:0 0 12px\">"
                + esc(sentence) + "</p>" + (link == null ? "" : "<p><a href=\"" + esc(link)
                + "\" style=\"color:#6d28d9\">Open the report in EasyBI</a></p>") + "</div><p style=\"font-size:12px;"
                + "color:#6b6880\">" + esc(why) + "</p></div></body></html>";
        String text = sentence + (link == null ? "" : "\n\nOpen the report: " + link) + "\n\n" + why + "\n";
        try {
            mailer.send(MailMessage.of(address.get(), subject, html, text));
        } catch (Mailer.MailOff | Mailer.SendFailed e) {
            return e.getMessage();
        }
        return null;
    }

    private void tellOwner(AppUser owner, RoutineRow routine, String runKey, List<String> lines) {
        String body = String.join("; ", lines) + ".";
        feed.add(new NewItem(owner.id(), FeedType.DELIVERY_FAILED, "Alert emails of “" + routine.name()
                + "” did not reach everyone", body.length() > 4000 ? body.substring(0, 3999) + "…" : body,
                Severity.WARNING, routine.reportId(), null, routine.id(), null, false, "routine-email:" + runKey));
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
