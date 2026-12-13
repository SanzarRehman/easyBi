package com.easybi.subscription;

import com.easybi.common.ApiException;
import com.easybi.dashboard.DashboardService;
import com.easybi.identity.AppUser;
import com.easybi.mail.UserEmails;
import com.easybi.report.ReportService;
import com.easybi.subscription.SubscriptionApi.ItemType;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import com.easybi.identity.UserRepository;
import org.springframework.stereotype.Component;

/**
 * What subscriptions and alert emails are about (a report or a dashboard) and who may receive them: EasyBI users
 * only (never free-text addresses), each able to read the item themselves. Anyone may send it to themselves;
 * adding other people needs edit rights on the item's workspace.
 */
@Component
public class DeliveryItems {

    /** The item as the caller sees it. */
    public record Item(ItemType type, long id, String name, long workspaceId, MemberRole role) {
        public boolean canManageOthers() {
            return WorkspaceAccess.canEdit(role);
        }
    }

    private final ReportService reports;
    private final DashboardService dashboards;
    private final UserRepository users;
    private final UserEmails emails;

    public DeliveryItems(ReportService reports, DashboardService dashboards, UserRepository users, UserEmails emails) {
        this.reports = reports;
        this.dashboards = dashboards;
        this.users = users;
        this.emails = emails;
    }

    /** The item as {@code user} sees it; the same 404 as opening it when they cannot. */
    public Item require(AppUser user, ItemType type, long id) {
        if (type == ItemType.REPORT) {
            ReportService.Visible v = reports.visible(user, id, null);
            return new Item(type, id, v.version().name(), v.report().workspaceId(), v.role());
        }
        DashboardService.Visible v = dashboards.visible(user, id, null);
        return new Item(type, id, v.version().name(), v.dashboard().workspaceId(), v.role());
    }

    public Optional<Item> find(AppUser user, ItemType type, long id) {
        try {
            return Optional.of(require(user, type, id));
        } catch (ApiException e) {
            return Optional.empty();
        }
    }

    /** An enabled user by id, as the scheduler runs as them. */
    public Optional<AppUser> user(long id) {
        return users.findById(id).map(row -> row.user().withoutPassword()).filter(AppUser::enabled);
    }

    /**
     * Checks a recipient list for {@code caller} on {@code item}: at most {@code max} distinct users, each enabled
     * and able to read the item; anyone but the caller needs {@link Item#canManageOthers()}. Null or empty means
     * the caller only. 400 or 403 with the names of who cannot be added.
     */
    public List<Long> checkRecipients(AppUser caller, Item item, List<Long> ids, int max) {
        Set<Long> wanted = new LinkedHashSet<>();
        if (ids == null || ids.isEmpty()) {
            wanted.add(caller.id());
        } else {
            for (Long id : ids) {
                if (id == null) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Recipients are EasyBI users, given by id");
                }
                wanted.add(id);
            }
        }
        if (wanted.size() > max) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "At most " + max + " recipients");
        }
        if (!item.canManageOthers() && wanted.stream().anyMatch(id -> id != caller.id())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only editors of the workspace can send this to other "
                    + "people; you can subscribe yourself");
        }
        List<String> problems = new ArrayList<>();
        for (long id : wanted) {
            Optional<AppUser> user = id == caller.id() ? Optional.of(caller) : user(id);
            if (user.isEmpty()) {
                problems.add("user " + id + " does not exist or is disabled");
            } else if (find(user.get(), item.type(), item.id()).isEmpty()) {
                problems.add(user.get().username() + " cannot open this " + item.type().name().toLowerCase(
                        java.util.Locale.ROOT));
            }
        }
        if (!problems.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "These people cannot receive it: "
                    + String.join("; ", problems));
        }
        return List.copyOf(wanted);
    }

    public Map<Long, Boolean> haveEmail(List<Long> userIds) {
        return emails.have(userIds);
    }
}
