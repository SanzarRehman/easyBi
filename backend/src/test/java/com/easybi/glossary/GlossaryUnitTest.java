package com.easybi.glossary;

import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.common.ApiException;
import com.easybi.glossary.GlossaryApi.ChangeType;
import com.easybi.glossary.GlossaryApi.RevisionStatus;
import com.easybi.glossary.GlossaryApi.TargetType;
import com.easybi.glossary.GlossaryApi.TermStatus;
import com.easybi.glossary.GlossaryLookup.MatchedTerm;
import com.easybi.glossary.GlossaryLookup.Target;
import com.easybi.glossary.TermWorkflow.Action;
import com.easybi.glossary.TermWorkflow.State;
import com.easybi.glossary.TermWorkflow.Transition;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GlossaryUnitTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private static State draft() {
        return new State(TermStatus.DRAFT, null);
    }

    private static State inReview() {
        return new State(TermStatus.IN_REVIEW, null);
    }

    private static State approved(RevisionStatus revision) {
        return new State(TermStatus.APPROVED, revision);
    }

    private static State deprecated() {
        return new State(TermStatus.DEPRECATED, null);
    }

    private static void illegal(State state, Action action) {
        assertThatThrownBy(() -> TermWorkflow.apply(state, action))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void termsMoveFromDraftThroughReviewToApprovedAndDeprecated() {
        Transition submit = TermWorkflow.apply(draft(), Action.SUBMIT);
        assertThat(submit.status()).isEqualTo(TermStatus.IN_REVIEW);
        assertThat(submit.change()).isEqualTo(ChangeType.SUBMITTED);

        Transition approve = TermWorkflow.apply(inReview(), Action.APPROVE);
        assertThat(approve.status()).isEqualTo(TermStatus.APPROVED);
        assertThat(approve.applyRevision()).isFalse();

        Transition reject = TermWorkflow.apply(inReview(), Action.REJECT);
        assertThat(reject.status()).isEqualTo(TermStatus.DRAFT);
        assertThat(reject.change()).isEqualTo(ChangeType.REJECTED);

        Transition deprecate = TermWorkflow.apply(approved(null), Action.DEPRECATE);
        assertThat(deprecate.status()).isEqualTo(TermStatus.DEPRECATED);
        assertThat(deprecate.discardRevision()).isFalse();
        assertThat(TermWorkflow.apply(approved(RevisionStatus.DRAFT), Action.DEPRECATE).discardRevision()).isTrue();

        Transition restore = TermWorkflow.apply(deprecated(), Action.RESTORE);
        assertThat(restore.status()).isEqualTo(TermStatus.APPROVED);
        assertThat(restore.change()).isEqualTo(ChangeType.RESTORED);
    }

    @Test
    void editingAnApprovedTermMakesARevisionWithItsOwnReview() {
        Transition edit = TermWorkflow.apply(approved(null), Action.EDIT);
        assertThat(edit.status()).isEqualTo(TermStatus.APPROVED);
        assertThat(edit.revision()).isEqualTo(RevisionStatus.DRAFT);
        assertThat(edit.change()).isEqualTo(ChangeType.REVISION_SAVED);
        assertThat(TermWorkflow.apply(approved(RevisionStatus.IN_REVIEW), Action.EDIT).revision())
                .isEqualTo(RevisionStatus.DRAFT);

        Transition submit = TermWorkflow.apply(approved(RevisionStatus.DRAFT), Action.SUBMIT);
        assertThat(submit.revision()).isEqualTo(RevisionStatus.IN_REVIEW);
        assertThat(submit.change()).isEqualTo(ChangeType.REVISION_SUBMITTED);

        Transition approve = TermWorkflow.apply(approved(RevisionStatus.IN_REVIEW), Action.APPROVE);
        assertThat(approve.applyRevision()).isTrue();
        assertThat(approve.revision()).isNull();
        assertThat(approve.change()).isEqualTo(ChangeType.REVISION_APPROVED);

        Transition reject = TermWorkflow.apply(approved(RevisionStatus.IN_REVIEW), Action.REJECT);
        assertThat(reject.status()).isEqualTo(TermStatus.APPROVED);
        assertThat(reject.revision()).isEqualTo(RevisionStatus.DRAFT);

        assertThat(TermWorkflow.apply(draft(), Action.EDIT).change()).isEqualTo(ChangeType.UPDATED);
        assertThat(TermWorkflow.apply(inReview(), Action.EDIT).status()).isEqualTo(TermStatus.IN_REVIEW);
    }

    @Test
    void everyOtherTransitionIsAConflict() {
        illegal(inReview(), Action.SUBMIT);
        illegal(approved(null), Action.SUBMIT);
        illegal(approved(RevisionStatus.IN_REVIEW), Action.SUBMIT);
        illegal(deprecated(), Action.SUBMIT);
        illegal(draft(), Action.APPROVE);
        illegal(approved(null), Action.APPROVE);
        illegal(approved(RevisionStatus.DRAFT), Action.APPROVE);
        illegal(deprecated(), Action.APPROVE);
        illegal(draft(), Action.REJECT);
        illegal(approved(RevisionStatus.DRAFT), Action.REJECT);
        illegal(draft(), Action.DEPRECATE);
        illegal(inReview(), Action.DEPRECATE);
        illegal(deprecated(), Action.DEPRECATE);
        illegal(draft(), Action.RESTORE);
        illegal(approved(null), Action.RESTORE);
        illegal(deprecated(), Action.EDIT);
        illegal(inReview(), Action.DELETE);
        illegal(approved(null), Action.DELETE);
        illegal(deprecated(), Action.DELETE);
        illegal(deprecated(), Action.CHANGE_PARTS);
        assertThat(TermWorkflow.apply(draft(), Action.DELETE).status()).isEqualTo(TermStatus.DRAFT);
        assertThat(TermWorkflow.apply(approved(RevisionStatus.DRAFT), Action.CHANGE_PARTS).revision())
                .isEqualTo(RevisionStatus.DRAFT);
        assertThatThrownBy(() -> TermWorkflow.apply(approved(RevisionStatus.DRAFT), Action.APPROVE))
                .hasMessageContaining("APPROVED with a revision in DRAFT");
    }

    @Test
    void keysAreCheckedOrDerivedFromTheName() {
        assertThat(GlossaryText.key(null, "Net Revenue (EUR)")).isEqualTo("net_revenue_eur");
        assertThat(GlossaryText.key("  ", "Café Crème")).isEqualTo("cafe_creme");
        assertThat(GlossaryText.key(null, "2024 bookings")).isEqualTo("t_2024_bookings");
        assertThat(GlossaryText.key(null, "!!!")).isEqualTo("t");
        assertThat(GlossaryText.key(null, "x".repeat(100))).hasSize(80);
        assertThat(GlossaryText.key("finance.revenue-net_2", "ignored")).isEqualTo("finance.revenue-net_2");
        assertThatThrownBy(() -> GlossaryText.key("Revenue", "x")).isInstanceOf(ApiException.class)
                .hasMessageContaining("lower-case letter");
        assertThatThrownBy(() -> GlossaryText.key("1abc", "x")).isInstanceOf(ApiException.class);
    }

    @Test
    void textIsTrimmedRequiredAndCapped() {
        assertThat(GlossaryText.required("  a  ", "name", 5)).isEqualTo("a");
        assertThat(GlossaryText.optional("   ", "comment", 5)).isNull();
        assertThat(GlossaryText.optional(null, "comment", 5)).isNull();
        assertThatThrownBy(() -> GlossaryText.required(" ", "name", 5)).hasMessage("name is required");
        assertThatThrownBy(() -> GlossaryText.optional("toolong", "name", 5))
                .hasMessage("name must be at most 5 characters");
        assertThat(GlossaryText.normalize("Net-Revenue, (EUR)")).isEqualTo("net revenue eur");
        assertThat(GlossaryText.normalize(null)).isEmpty();
    }

    @Test
    void searchTextBecomesAPrefixQuery() {
        assertThat(TermRepository.tsQuery("Net rev'; drop")).isEqualTo("net:* & rev:* & drop:*");
        assertThat(TermRepository.tsQuery("!!")).isNull();
    }

    @Test
    void canonicalIdsReadAsDottedNames() {
        assertThat(MappingRepository.readable("src/sales/customer/full_name")).isEqualTo("sales.customer.full_name");
        assertThat(MappingRepository.readable("src/hr/odd%2Fname")).isEqualTo("hr.odd/name");
        assertThat(MappingRepository.readable("src/a+b/t")).isEqualTo("a+b.t");
        assertThat(MappingRepository.readable("plain")).isEqualTo("plain");
        assertThat(MappingRepository.readable(null)).isNull();
    }

    @Test
    void propertiesHaveSafeDefaultsAndBounds() {
        GlossaryProperties defaults = new GlossaryProperties(false, null);
        assertThat(defaults.ask().maxTerms()).isEqualTo(5);
        assertThat(defaults.ask().maxDefinitionChars()).isEqualTo(400);
        assertThat(defaults.ask().maxContextChars()).isEqualTo(2000);
        GlossaryProperties.Ask clamped = new GlossaryProperties.Ask(99, 1, 1_000_000);
        assertThat(clamped.maxTerms()).isEqualTo(20);
        assertThat(clamped.maxDefinitionChars()).isEqualTo(50);
        assertThat(clamped.maxContextChars()).isEqualTo(20000);
    }

    @Test
    void promptDataCarriesKindsMainTablesAndRelations() {
        GlossaryLookup lookup = new GlossaryLookup(null, new GlossaryProperties(false,
                new GlossaryProperties.Ask(5, 400, 4000)));
        MatchedTerm concept = new MatchedTerm(1, "a", "Customer", "Who buys", "Customer", List.of(), List.of(),
                new GlossaryLookup.Semantics("CONCEPT", 4L, "sales.customer", null, null, null,
                        List.of("Customer HAS Order")));
        MatchedTerm plain = new MatchedTerm(2, "b", "Region", "Where", "Region", List.of(), List.of(),
                new GlossaryLookup.Semantics(null, null, null, null, null, null, List.of("Region ATTRIBUTE_OF X")));
        MatchedTerm filter = new MatchedTerm(3, "c", "Open", "Not done", "Open", List.of(), List.of(),
                new GlossaryLookup.Semantics("FILTER", 5L, "sales.sales_order", "[status] = 'OPEN'", null, null,
                        List.of()));

        List<Map<String, Object>> data = lookup.promptData(List.of(concept, plain, filter));
        assertThat(data.get(0)).containsEntry("kind", "CONCEPT").containsEntry("mainTable", "sales.customer")
                .containsEntry("related", List.of("Customer HAS Order")).doesNotContainKey("rule");
        assertThat(data.get(1)).doesNotContainKeys("kind", "mainTable", "rule");
        assertThat(data.get(2).get("rule")).isEqualTo(Map.of("table", "sales.sales_order",
                "condition", "[status] = 'OPEN'"));
        assertThat(data.get(2)).doesNotContainKey("related");
    }

    @Test
    void promptDataIsCappedPerDefinitionAndInTotal() {
        GlossaryLookup lookup = new GlossaryLookup(null, new GlossaryProperties(false,
                new GlossaryProperties.Ask(5, 60, 200)));
        Target table = new Target(TargetType.TABLE, 1L, null, null, null, null, "sales.customer");
        MatchedTerm first = new MatchedTerm(1, "a", "Alpha", "d".repeat(500), "Alpha", List.of("al"),
                List.of(table));
        MatchedTerm second = new MatchedTerm(2, "b", "Beta", "short", "Beta", List.of(), List.of());
        MatchedTerm third = new MatchedTerm(3, "c", "Gamma", "e".repeat(500), "Gamma", List.of(), List.of());

        List<Map<String, Object>> data = lookup.promptData(List.of(first, second, third));
        assertThat(data).extracting(m -> m.get("term")).containsExactly("Alpha", "Beta");
        assertThat((String) data.getFirst().get("definition")).hasSize(61).endsWith("…");
        assertThat(data.getFirst().get("synonyms")).isEqualTo(List.of("al"));
        assertThat(data.getFirst().get("mappedTo")).isEqualTo(List.of("sales.customer"));
        assertThat(data.get(1)).doesNotContainKeys("synonyms", "mappedTo");
        assertThat(data.toString().length()).isLessThanOrEqualTo(200);

        GlossaryLookup tiny = new GlossaryLookup(null, new GlossaryProperties(false,
                new GlossaryProperties.Ask(5, 4000, 200)));
        List<Map<String, Object>> one = tiny.promptData(List.of(third, second));
        assertThat(one).hasSize(1);
        assertThat((String) one.getFirst().get("definition")).hasSize(101);
        assertThat(tiny.approvedTermsIn("  !! ", 5)).isEmpty();
        assertThat(tiny.approvedTermsIn("revenue", 0)).isEmpty();
    }

    @Test
    void askHintsWithoutTermsAreEmpty() {
        assertThat(GlossaryLookup.AskHints.NONE.isEmpty()).isTrue();
        assertThat(GlossaryLookup.AskHints.NONE.columnsOf(1)).isEmpty();
    }

    @Test
    void aiDraftsAreCleanedAndOnlyNewSynonymsKept() {
        AiCompletion completion = new AiCompletion("", json.readTree("""
                {"definition": "  Money\\n received   from sales. ",
                 "synonyms": ["Turnover", "revenue", "TURNOVER", "Sales", 7, "", "Income"]}"""),
                AiCompletion.Usage.UNKNOWN, "stop", "stub-model");
        GlossaryApi.AiDraft draft = GlossaryDraftService.parse(9, completion, "Revenue", List.of("Sales"));
        assertThat(draft.termId()).isEqualTo(9);
        assertThat(draft.definition()).isEqualTo("Money received from sales.");
        assertThat(draft.synonyms()).containsExactly("Turnover", "Income");
        assertThat(draft.model()).isEqualTo("stub-model");

        assertThat(GlossaryDraftService.clean("x".repeat(3000), GlossaryDraftService.MAX_DEFINITION)).hasSize(2000);
        assertThatThrownBy(() -> GlossaryDraftService.parse(1, new AiCompletion("", null,
                AiCompletion.Usage.UNKNOWN, null, null), "x", List.of())).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> GlossaryDraftService.parse(1, new AiCompletion("", json.readTree(
                "{\"definition\": \"   \", \"synonyms\": []}"), AiCompletion.Usage.UNKNOWN, null, null), "x",
                List.of())).isInstanceOf(AiException.class);
    }
}
