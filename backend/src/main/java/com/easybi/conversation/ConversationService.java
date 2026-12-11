package com.easybi.conversation;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.ask.AskApi.AskRequest;
import com.easybi.ai.ask.AskClarifications;
import com.easybi.ai.ask.AskClarifications.Chosen;
import com.easybi.ai.ask.JoinChoice;
import com.easybi.ai.ask.AskApi.AskResponse;
import com.easybi.ai.ask.AskApi.PriorTurn;
import com.easybi.ai.ask.AskService;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.common.AppClock;
import com.easybi.common.PageResult;
import com.easybi.conversation.ConversationApi.ConversationDetail;
import com.easybi.conversation.ConversationApi.ConversationSummary;
import com.easybi.conversation.ConversationApi.CreateRequest;
import com.easybi.conversation.ConversationApi.MessageRequest;
import com.easybi.conversation.ConversationApi.MessageRole;
import com.easybi.conversation.ConversationApi.MessageStatus;
import com.easybi.conversation.ConversationApi.MessageView;
import com.easybi.conversation.ConversationApi.StoredAnswer;
import com.easybi.conversation.ConversationApi.UpdateRequest;
import com.easybi.conversation.ConversationRepository.ConversationRow;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetService;
import com.easybi.identity.AppUser;
import com.easybi.library.LibraryService;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Conversations: the history of Ask, private to their owner (everyone else, administrators included, gets 404).
 * Each question is answered by {@link AskService} with the earlier questions and their query definitions as
 * context; answers are stored without result rows. When Ask asks back which join path is meant, the
 * clarification is stored; the user answers it by id and option, the question is asked again with that path, and
 * every path chosen in the conversation is used for later questions too. Conversations not touched for
 * {@code easybi.conversations.retention-days} are deleted by a daily job.
 */
@Service
public class ConversationService {

    private static final Logger log = LoggerFactory.getLogger(ConversationService.class);
    static final int MAX_TITLE = 80;
    static final int MAX_MESSAGES = 200;
    /** Ask failures that leave nothing to record: the assistant is off, busy, or the caller lost access. */
    private static final Set<HttpStatus> NOT_RECORDED = Set.of(HttpStatus.SERVICE_UNAVAILABLE,
            HttpStatus.TOO_MANY_REQUESTS, HttpStatus.NOT_FOUND);

    private final ConversationRepository repository;
    private final AskService ask;
    private final AskClarifications clarifications;
    private final AiGateway ai;
    private final WorkspaceAccess access;
    private final DatasetService datasets;
    private final QueryService queries;
    private final LibraryService library;
    private final AuditService audit;
    private final AppClock clock;
    private final TransactionTemplate tx;
    private final int retentionDays;
    private final boolean schedulerEnabled;

    public ConversationService(ConversationRepository repository, AskService ask, AskClarifications clarifications,
                               AiGateway ai,
                               WorkspaceAccess access, DatasetService datasets, QueryService queries,
                               LibraryService library, AuditService audit, AppClock clock, TransactionTemplate tx,
                               @Value("${easybi.conversations.retention-days:180}") int retentionDays,
                               @Value("${easybi.scheduler.enabled:true}") boolean schedulerEnabled) {
        if (retentionDays < 1) {
            throw new IllegalStateException("easybi.conversations.retention-days must be at least 1");
        }
        this.repository = repository;
        this.ask = ask;
        this.clarifications = clarifications;
        this.ai = ai;
        this.access = access;
        this.datasets = datasets;
        this.queries = queries;
        this.library = library;
        this.audit = audit;
        this.clock = clock;
        this.tx = tx;
        this.retentionDays = retentionDays;
        this.schedulerEnabled = schedulerEnabled;
    }

    public PageResult<ConversationSummary> list(AppUser user, String q, boolean archived, int page, int size) {
        PageResult.check(page, size);
        String like = PageResult.like(q);
        return new PageResult<>(repository.list(user.id(), like, archived, page, size), page, size,
                repository.count(user.id(), like, archived));
    }

    public ConversationDetail get(AppUser user, long id) {
        return detail(owned(user, id), null);
    }

    public ConversationDetail create(AppUser user, CreateRequest request) {
        ai.requireEnabled(Feature.ASK);
        if (request == null || request.workspaceId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the workspace to ask in (workspaceId)");
        }
        String question = question(request.question());
        long workspaceId = request.workspaceId();
        access.require(user, workspaceId, MemberRole.VIEWER, "Workspace");
        checkDataset(user, workspaceId, request.datasetId());
        AskRequest asked = new AskRequest(workspaceId, question, request.datasetId(), false);
        Turn turn = askNow(user, asked, Boolean.TRUE.equals(request.run()), List.of(), List.of());
        long id = tx.execute(status -> {
            long created = repository.insert(user.id(), workspaceId, title(question));
            repository.addMessage(created, MessageRole.USER, question, null, MessageStatus.SUCCESS, null);
            return created;
        });
        long answerId = store(user, id, asked, turn, List.of());
        return detail(owned(user, id), new Fresh(answerId, turn.result(), turn.resultError()));
    }

    public ConversationDetail post(AppUser user, long id, MessageRequest request) {
        ai.requireEnabled(Feature.ASK);
        ConversationRow conversation = owned(user, id);
        if (request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Ask a question of at most 1000 characters");
        }
        // Answering a clarification: the stored clarification (of this conversation) gives the question and path.
        Chosen chosen = request.clarificationId() == null ? null
                : clarifications.choose(user, request.clarificationId(), request.choice(), id);
        String question = chosen != null ? chosen.question() : question(request.question());
        access.require(user, conversation.workspaceId(), MemberRole.VIEWER, "Workspace");
        Long datasetId = chosen != null ? chosen.datasetId() : request.datasetId();
        checkDataset(user, conversation.workspaceId(), datasetId);
        if (repository.messageCount(id) + 2 > MAX_MESSAGES) {
            throw new ApiException(HttpStatus.CONFLICT, "This conversation is full; start a new one");
        }
        List<PriorTurn> history = history(repository.messages(id));
        List<JoinChoice> choices = new ArrayList<>(clarifications.chosenIn(id));
        if (chosen != null) {
            choices.add(chosen.path());
        }
        AskRequest asked = new AskRequest(conversation.workspaceId(), question, datasetId, false);
        Turn turn = askNow(user, asked, Boolean.TRUE.equals(request.run()), history, choices);
        tx.executeWithoutResult(status -> {
            repository.lock(id);
            if (chosen != null) {
                clarifications.markChosen(chosen);
            }
            repository.addMessage(id, MessageRole.USER, question, null, MessageStatus.SUCCESS, null,
                    chosen == null ? null : chosen.clarificationId(), chosen == null ? null : chosen.option());
        });
        long answerId = store(user, id, asked, turn, choices);
        return detail(owned(user, id), new Fresh(answerId, turn.result(), turn.resultError()));
    }

    public ConversationDetail update(AppUser user, long id, UpdateRequest request) {
        owned(user, id);
        if (request == null || request.title() == null && request.archived() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Give a new title or archived");
        }
        if (request.title() != null) {
            String title = request.title().trim().replaceAll("\\s+", " ");
            if (title.isEmpty() || title.length() > 200) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "A title needs 1 to 200 characters");
            }
            repository.rename(id, title);
        }
        if (request.archived() != null) {
            repository.setArchived(id, request.archived());
        }
        return get(user, id);
    }

    public void delete(AppUser user, long id) {
        ConversationRow conversation = owned(user, id);
        repository.delete(id);
        audit.record(user.username(), "CONVERSATION_DELETED", "CONVERSATION", id,
                Map.of("workspaceId", conversation.workspaceId()));
    }

    /** Daily: deletes conversations older than the retention period, then favorites and recents of gone items. */
    @Scheduled(cron = "${easybi.conversations.cleanup-cron:0 15 3 * * *}", zone = "${easybi.timezone:}")
    public void scheduledCleanup() {
        if (schedulerEnabled) {
            cleanup();
        }
    }

    public int cleanup() {
        int deleted = repository.deleteOlderThan(clock.offsetNow().minusDays(retentionDays));
        clarifications.deleteUnboundOlderThan(clock.offsetNow().minusDays(retentionDays));
        int dangling = library.removeDangling();
        if (deleted > 0 || dangling > 0) {
            log.info("Retention: deleted {} conversation(s) older than {} days and {} stale favorite(s)/recent(s)",
                    deleted, retentionDays, dangling);
        }
        if (deleted > 0) {
            audit.record("system", "CONVERSATIONS_EXPIRED", "CONVERSATION", null,
                    Map.of("deleted", deleted, "retentionDays", retentionDays));
        }
        return deleted;
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    /**
     * The answer to one question: stored as SUCCESS with the draft, or FAILED with the error. {@code response} is the
     * Ask response (null when it failed): its clarification still carries the verified paths, for storing.
     */
    private record Turn(StoredAnswer answer, String error, QueryResult result, String resultError,
                        AskResponse response) {
        Turn(StoredAnswer answer, String error, QueryResult result, String resultError) {
            this(answer, error, result, resultError, null);
        }
    }

    /** The message just created, to which this response attaches the run result. */
    private record Fresh(long messageId, QueryResult result, String resultError) {
    }

    private Turn askNow(AppUser user, AskRequest request, boolean run, List<PriorTurn> history,
                        List<JoinChoice> choices) {
        AskResponse response;
        try {
            response = ask.ask(user, request, history, choices);
        } catch (ApiException e) {
            if (NOT_RECORDED.contains(e.status())) {
                throw e;
            }
            return new Turn(null, e.getMessage(), null, null);
        }
        StoredAnswer answer = new StoredAnswer(response.datasetId(), response.datasetName(),
                response.proposedDataset(), response.query(), response.visual(), response.title(),
                response.explanation(), response.assumptions(), response.warnings(), response.repairRounds());
        if (!run || response.datasetId() == null) {
            return new Turn(answer, null, null, run && response.clarification() == null
                    ? "The query was not run because its dataset is only proposed" : null, response);
        }
        try {
            return new Turn(answer, null, queries.run(user, response.query()), null, response);
        } catch (ApiException e) {
            return new Turn(answer, null, null, e.getMessage(), response);
        }
    }

    /** Stores the answer; a clarification is stored first, so the stored answer carries its id. */
    private long store(AppUser user, long conversationId, AskRequest asked, Turn turn, List<JoinChoice> choices) {
        StoredAnswer answer = turn.answer();
        if (answer != null && turn.response() != null && turn.response().clarification() != null) {
            AskResponse remembered = clarifications.remember(user, asked, conversationId, choices, turn.response());
            answer = new StoredAnswer(answer.datasetId(), answer.datasetName(), answer.proposedDataset(),
                    answer.query(), answer.visual(), answer.title(), answer.explanation(), answer.assumptions(),
                    answer.warnings(), answer.repairRounds(), remembered.clarification());
        }
        return repository.addMessage(conversationId, MessageRole.ASSISTANT, null, answer,
                turn.answer() == null ? MessageStatus.FAILED : MessageStatus.SUCCESS,
                turn.error() == null ? null : cap(turn.error(), 1000));
    }

    /** Questions with their successful answers' queries, oldest first. */
    static List<PriorTurn> history(List<MessageView> messages) {
        List<PriorTurn> turns = new ArrayList<>();
        for (int i = 0; i + 1 < messages.size(); i++) {
            MessageView q = messages.get(i);
            MessageView a = messages.get(i + 1);
            if (q.role() == MessageRole.USER && a.role() == MessageRole.ASSISTANT
                    && a.status() == MessageStatus.SUCCESS && a.answer() != null
                    && a.answer().clarification() == null) {
                turns.add(new PriorTurn(q.question(), a.answer().datasetId(), a.answer().query()));
            }
        }
        return turns;
    }

    private ConversationDetail detail(ConversationRow c, Fresh fresh) {
        List<MessageView> messages = repository.messages(c.id());
        if (fresh != null) {
            messages = messages.stream().map(m -> m.id() != fresh.messageId() ? m
                    : m.withResult(fresh.result(), fresh.resultError())).toList();
        }
        return new ConversationDetail(c.id(), c.title(), c.titleCustom(), c.workspaceId(), c.workspaceName(),
                c.archived(), c.favorite(), c.createdAt(), c.updatedAt(), messages);
    }

    private ConversationRow owned(AppUser user, long id) {
        return repository.find(user.id(), id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Conversation not found"));
    }

    private void checkDataset(AppUser user, long workspaceId, Long datasetId) {
        if (datasetId == null) {
            return;
        }
        Dataset dataset = datasets.readable(user, datasetId).dataset();
        if (dataset.workspaceId() != workspaceId) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "That dataset is not in this conversation's workspace");
        }
    }

    private static String question(String question) {
        String q = question == null ? "" : question.trim();
        if (q.isEmpty() || q.length() > 1000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Ask a question of at most 1000 characters");
        }
        return q;
    }

    /** The first question, on one line, at most {@value #MAX_TITLE} characters. */
    static String title(String question) {
        String oneLine = question.trim().replaceAll("\\s+", " ");
        return oneLine.length() <= MAX_TITLE ? oneLine : oneLine.substring(0, MAX_TITLE - 1).trim() + "…";
    }

    private static String cap(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }
}
