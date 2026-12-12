package com.easybi.conversation;

import com.easybi.ai.ask.AskApi.Clarification;
import com.easybi.ai.ask.AskApi.PriorTurn;
import com.easybi.conversation.ConversationApi.MessageRole;
import com.easybi.conversation.ConversationApi.MessageStatus;
import com.easybi.conversation.ConversationApi.MessageView;
import com.easybi.conversation.ConversationApi.StoredAnswer;
import com.easybi.query.QueryDefinition;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConversationUnitTest {

    @Test
    void titlesAreTheFirstQuestionOnOneLineAndShort() {
        assertThat(ConversationService.title("  Revenue\n by   status  ")).isEqualTo("Revenue by status");
        String long90 = "x".repeat(90);
        assertThat(ConversationService.title(long90)).hasSize(80).endsWith("…");
        assertThat(ConversationService.title("y".repeat(80))).hasSize(80).doesNotContain("…");
    }

    private static MessageView user(long id, String question) {
        return new MessageView(id, MessageRole.USER, question, null, MessageStatus.SUCCESS, null, null, null, null);
    }

    private static MessageView answer(long id, Long datasetId) {
        QueryDefinition query = new QueryDefinition(datasetId, List.of(), List.of(), List.of(), List.of(), null);
        return new MessageView(id, MessageRole.ASSISTANT, null, new StoredAnswer(datasetId, "D", null, query, null,
                "t", "e", List.of(), List.of(), 0), MessageStatus.SUCCESS, null, null, null, null);
    }

    private static MessageView failed(long id) {
        return new MessageView(id, MessageRole.ASSISTANT, null, null, MessageStatus.FAILED, "no", null, null, null);
    }

    @Test
    void historyPairsQuestionsWithTheirSuccessfulAnswers() {
        List<PriorTurn> turns = ConversationService.history(List.of(user(1, "a"), answer(2, 7L), user(3, "b"),
                failed(4), user(5, "c"), answer(6, 8L), user(7, "dangling")));
        assertThat(turns).extracting(PriorTurn::question).containsExactly("a", "c");
        assertThat(turns).extracting(PriorTurn::datasetId).containsExactly(7L, 8L);
        assertThat(turns.getFirst().query().datasetId()).isEqualTo(7L);
        assertThat(ConversationService.history(List.of())).isEmpty();
    }

    @Test
    void aClarificationIsNotContextButTheAnswerToItsChoiceIs() {
        MessageView asked = new MessageView(2, MessageRole.ASSISTANT, null, new StoredAnswer(null, null, null, null,
                null, null, "Which?", List.of(), List.of(), 0, new Clarification(9L, "Which?", List.of("a", "b"),
                null)), MessageStatus.SUCCESS, null, null, null, null);
        MessageView choice = new MessageView(3, MessageRole.USER, "q", null, MessageStatus.SUCCESS, null, null, null,
                null, 9L, "b", null);
        List<PriorTurn> turns = ConversationService.history(List.of(user(1, "q"), asked, choice, answer(4, 7L)));
        assertThat(turns).extracting(PriorTurn::question).containsExactly("q");
        assertThat(turns.getFirst().datasetId()).isEqualTo(7L);
        assertThat(choice.withResult(null, "x").choice()).isEqualTo("b");
    }
}
