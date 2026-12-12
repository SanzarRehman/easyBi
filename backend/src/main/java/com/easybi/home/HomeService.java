package com.easybi.home;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.common.AppClock;
import com.easybi.conversation.ConversationApi.ConversationSummary;
import com.easybi.conversation.ConversationService;
import com.easybi.dataset.DatasetApi.DatasetSummary;
import com.easybi.dataset.DatasetApi.FieldAccess;
import com.easybi.dataset.DatasetApi.FieldView;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetService;
import com.easybi.feed.FeedApi.FeedItem;
import com.easybi.feed.FeedService;
import com.easybi.identity.AppUser;
import com.easybi.library.LibraryApi.LibraryItem;
import com.easybi.library.LibraryApi.Tab;
import com.easybi.library.LibraryService;
import com.easybi.workspace.WorkspaceService;
import com.easybi.workspace.WorkspaceService.WorkspaceView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** The chat-first home page in one request: greeting, suggestions and previews of the caller's own things. */
@Service
public class HomeService {

    static final int SUGGESTIONS = 6;
    static final int DATASETS_SCANNED = 10;

    /** A question to start a conversation with, in the dataset's workspace. */
    public record SuggestedQuestion(String question, long workspaceId, long datasetId, String datasetName) {
    }

    public record HomeView(String displayName, String greeting, boolean aiEnabled,
                           List<SuggestedQuestion> suggestedQuestions, List<ConversationSummary> recentConversations,
                           List<LibraryItem> favorites, List<LibraryItem> recentItems, List<FeedItem> feedPreview,
                           long unreadFeedCount, List<WorkspaceView> spaces) {
    }

    private final AppClock clock;
    private final AiGateway ai;
    private final DatasetService datasets;
    private final ConversationService conversations;
    private final LibraryService library;
    private final FeedService feed;
    private final WorkspaceService workspaces;

    public HomeService(AppClock clock, AiGateway ai, DatasetService datasets, ConversationService conversations,
                       LibraryService library, FeedService feed, WorkspaceService workspaces) {
        this.clock = clock;
        this.ai = ai;
        this.datasets = datasets;
        this.conversations = conversations;
        this.library = library;
        this.feed = feed;
        this.workspaces = workspaces;
    }

    public HomeView home(AppUser user) {
        List<WorkspaceView> spaces = workspaces.list(user).stream()
                .sorted(Comparator.comparing((WorkspaceView w) -> !w.favorite())).limit(6).toList();
        return new HomeView(user.displayName(), greeting(clock.zonedNow().getHour()), ai.enabled(Feature.ASK),
                suggestions(user), conversations.list(user, null, false, 0, 5).items(),
                library.list(user, Tab.FAVORITES, null, null, null, 0, 8).items(),
                library.list(user, Tab.RECENT, null, null, null, 0, 8).items(),
                feed.page(user, null, 5, false).items(), feed.unread(user), spaces);
    }

    static String greeting(int hour) {
        if (hour >= 5 && hour < 12) {
            return "Good morning";
        }
        return hour >= 12 && hour < 18 ? "Good afternoon" : "Good evening";
    }

    /**
     * Deterministic questions from the datasets the caller may read (most recently changed first), using only
     * fields visible to them: "How many X by <date field> per month?" first, then "Top 10 <text field> by
     * <number measure>".
     */
    List<SuggestedQuestion> suggestions(AppUser user) {
        List<DatasetSummary> readable = datasets.list(user, null, null).stream()
                .sorted(Comparator.comparing(DatasetSummary::updatedAt).reversed()).limit(DATASETS_SCANNED).toList();
        List<SuggestedQuestion> trends = new ArrayList<>();
        List<SuggestedQuestion> tops = new ArrayList<>();
        for (DatasetSummary s : readable) {
            Dataset d = datasets.load(s.id());
            List<FieldView> visible = datasets.fieldViews(user, d.tables(), d.fields()).stream()
                    .filter(f -> f.access() == FieldAccess.VISIBLE && f.columnExists()).toList();
            first(visible, f -> f.dataType().temporal()).ifPresent(date -> trends.add(new SuggestedQuestion(
                    "How many " + d.name() + " by " + date.label() + " per month?", d.workspaceId(), d.id(),
                    d.name())));
            Optional<FieldView> dimension = first(visible, f -> f.role() == FieldRole.DIMENSION
                    && f.dataType() == DataKind.TEXT);
            Optional<FieldView> measure = first(visible, f -> f.role() == FieldRole.MEASURE
                    && f.dataType() == DataKind.NUMBER);
            if (dimension.isPresent() && measure.isPresent()) {
                tops.add(new SuggestedQuestion("Top 10 " + dimension.get().label() + " by " + measure.get().label(),
                        d.workspaceId(), d.id(), d.name()));
            }
        }
        List<SuggestedQuestion> all = new ArrayList<>();
        for (int i = 0; all.size() < SUGGESTIONS && (i < trends.size() || i < tops.size()); i++) {
            if (i < trends.size()) {
                all.add(trends.get(i));
            }
            if (i < tops.size() && all.size() < SUGGESTIONS) {
                all.add(tops.get(i));
            }
        }
        return List.copyOf(all);
    }

    private static Optional<FieldView> first(List<FieldView> fields, java.util.function.Predicate<FieldView> test) {
        return fields.stream().filter(test).findFirst();
    }
}
