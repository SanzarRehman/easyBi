package com.easybi.ai.ask;

import com.easybi.ai.ask.AskApi.AskRequest;
import com.easybi.ai.ask.AskApi.AskResponse;
import com.easybi.ai.ask.AskApi.Clarification;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Clarifications Ask asked back (several equally short verified join paths) and the user's choices. A clarification
 * is stored with the verified paths behind its options; the user answers it by id and option index, so the path
 * the planner then uses always comes from the server, and only the owner can answer. Choices made for a question
 * (and, in a conversation, for every earlier question) go back to the planner so the same clarification is not
 * asked again.
 */
@Service
public class AskClarifications {

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };
    private static final TypeReference<List<JoinChoice>> CHOICES = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AskService ask;

    public AskClarifications(JdbcClient jdbc, JsonMapper json, AskService ask) {
        this.jdbc = jdbc;
        this.json = json;
        this.ask = ask;
    }

    /** A stored clarification answered: the question to ask again, and the paths to use (earlier ones first). */
    public record Chosen(long clarificationId, long workspaceId, String question, Long datasetId, int choice,
                         String option, JoinChoice path, List<JoinChoice> choices) {
    }

    /**
     * Ask outside a conversation ({@code POST /api/ai/ask}): a plain question, or the answer to a clarification of
     * the caller's that belongs to no conversation. A clarification in the response is stored and gets its id.
     */
    public AskResponse ask(AppUser user, AskRequest request) {
        if (request == null || request.clarificationId() == null) {
            return remember(user, request, null, List.of(), ask.ask(user, request));
        }
        Chosen chosen = choose(user, request.clarificationId(), request.choice(), null);
        AskRequest again = new AskRequest(chosen.workspaceId(), chosen.question(), chosen.datasetId(), request.run());
        AskResponse response = ask.ask(user, again, List.of(), chosen.choices());
        markChosen(chosen);
        return remember(user, again, null, chosen.choices(), response);
    }

    /**
     * Checks a choice: the clarification must be the caller's (else 404), belong to {@code conversationId} (null:
     * to no conversation; else 404), and the choice must be one of its options (else 400).
     */
    public Chosen choose(AppUser user, Long clarificationId, Integer choice, Long conversationId) {
        if (clarificationId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Say which clarification you answer (clarificationId)");
        }
        Row row = jdbc.sql("""
                        select id, workspace_id, conversation_id, question, dataset_id, options::text as options,
                               paths::text as paths, earlier::text as earlier
                        from ask_clarification where id = ? and owner_id = ?""")
                .params(clarificationId, user.id())
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getLong("workspace_id"),
                        (Long) rs.getObject("conversation_id"), rs.getString("question"),
                        (Long) rs.getObject("dataset_id"), json.readValue(rs.getString("options"), STRINGS),
                        json.readValue(rs.getString("paths"), CHOICES),
                        json.readValue(rs.getString("earlier"), CHOICES)))
                .optional()
                .filter(r -> conversationId == null ? r.conversationId() == null
                        : conversationId.equals(r.conversationId()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Clarification not found"));
        if (choice == null || choice < 0 || choice >= row.options().size() || choice >= row.paths().size()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose one of the offered options (choice 0 to "
                    + (row.options().size() - 1) + ")");
        }
        JoinChoice path = row.paths().get(choice);
        List<JoinChoice> choices = new ArrayList<>(row.earlier());
        choices.add(path);
        return new Chosen(row.id(), row.workspaceId(), row.question(), row.datasetId(), choice,
                row.options().get(choice), path, List.copyOf(choices));
    }

    /** Records the choice (once the question was asked again with it). */
    public void markChosen(Chosen chosen) {
        jdbc.sql("update ask_clarification set chosen = ?, chosen_at = now() where id = ?")
                .params(chosen.choice(), chosen.clarificationId()).update();
    }

    /** The paths chosen in a conversation, oldest choice first. */
    public List<JoinChoice> chosenIn(long conversationId) {
        return jdbc.sql("""
                        select paths -> chosen as path from ask_clarification
                        where conversation_id = ? and chosen is not null order by chosen_at, id""")
                .param(conversationId)
                .query((rs, i) -> json.readValue(rs.getString("path"), JoinChoice.class))
                .list();
    }

    /**
     * Stores the response's clarification, if any (with {@code earlier}, the paths already chosen for this
     * question), and returns the response with the clarification's id; other responses are returned as they are.
     */
    public AskResponse remember(AppUser user, AskRequest request, Long conversationId, List<JoinChoice> earlier,
                                AskResponse response) {
        Clarification c = response.clarification();
        if (c == null) {
            return response;
        }
        long id = jdbc.sql("""
                        insert into ask_clarification (owner_id, workspace_id, conversation_id, question, dataset_id,
                                                       prompt, options, paths, earlier)
                        values (?, ?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), cast(? as jsonb))
                        returning id""")
                .params(user.id(), request.workspaceId(), conversationId, request.question().trim(),
                        request.datasetId(), cap(c.question(), 1000), json.writeValueAsString(c.options()),
                        json.writeValueAsString(c.paths()), json.writeValueAsString(earlier))
                .query(Long.class).single();
        return new AskResponse(response.datasetId(), response.datasetName(), response.proposedDataset(),
                response.query(), response.visual(), response.title(), response.explanation(), response.assumptions(),
                response.warnings(), response.result(), response.repairRounds(), c.withId(id), response.agent());
    }

    /** Deletes clarifications outside conversations created before {@code cutoff}; returns how many. */
    public int deleteUnboundOlderThan(OffsetDateTime cutoff) {
        return jdbc.sql("delete from ask_clarification where conversation_id is null and created_at < ?")
                .param(cutoff).update();
    }

    private record Row(long id, long workspaceId, Long conversationId, String question, Long datasetId,
                       List<String> options, List<JoinChoice> paths, List<JoinChoice> earlier) {
    }

    private static String cap(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }
}
