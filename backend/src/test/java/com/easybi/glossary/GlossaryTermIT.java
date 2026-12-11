package com.easybi.glossary;

import com.easybi.SemanticTestSupport;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Domains, terms, synonyms, the review workflow, revisions of approved terms, history and roles. */
class GlossaryTermIT extends SemanticTestSupport {

    @Autowired
    private TermReviewService reviewService;

    private static final String TERMS = "/api/glossary/terms";

    private JsonNode createTerm(MockHttpSession session, String name, Object... more) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("definition", "Definition of " + name);
        for (int i = 0; i < more.length; i += 2) {
            body.put((String) more[i], more[i + 1]);
        }
        return body(post(session, TERMS, body), 201);
    }

    private JsonNode act(MockHttpSession session, long id, String action, Map<String, Object> body, int status) {
        return body(post(session, TERMS + "/" + id + "/" + action, body), status);
    }

    private JsonNode search(String q) {
        return body(mvc.get().uri(TERMS + "?q={q}", q).session(admin).exchange(), 200);
    }

    private long approvedTerm(String name, Object... more) {
        long id = createTerm(admin, name, more).get("id").asLong();
        act(admin, id, "submit", Map.of(), 200);
        act(admin, id, "approve", Map.of(), 200);
        return id;
    }

    @Test
    void domainsFormATreeAndAreAudited() {
        String name = unique("Finance");
        JsonNode finance = body(post(admin, "/api/glossary/domains", Map.of("name", name, "description", "Money")),
                201);
        long financeId = finance.get("id").asLong();
        assertThat(finance.get("key").asString()).isEqualTo(name.toLowerCase());
        assertThat(finance.get("createdBy").asString()).isEqualTo("admin");
        assertThat(countAudit("GLOSSARY_DOMAIN_CREATED", financeId)).isEqualTo(1);

        assertThat(post(admin, "/api/glossary/domains", Map.of("name", name.toUpperCase()))).hasStatus(409);
        assertThat(post(admin, "/api/glossary/domains", Map.of("name", " "))).hasStatus(400);
        assertThat(post(admin, "/api/glossary/domains", Map.of("name", "x", "parentId", 999999))).hasStatus(400);
        assertThat(post(admin, "/api/glossary/domains", Map.of("name", "x", "ownerId", 999999))).hasStatus(400);
        assertThat(post(admin, "/api/glossary/domains", Map.of("name", "x", "key", "Bad Key"))).hasStatus(400);

        long adminId = userId(admin);
        JsonNode revenue = body(post(admin, "/api/glossary/domains", Map.of("name", "Revenue", "key",
                unique("rev"), "parentId", financeId, "ownerId", adminId)), 201);
        long revenueId = revenue.get("id").asLong();
        assertThat(revenue.get("parent").get("id").asLong()).isEqualTo(financeId);
        assertThat(revenue.get("owner").get("username").asString()).isEqualTo("admin");

        assertThat(detail(put(admin, "/api/glossary/domains/" + financeId, Map.of("name", name, "parentId",
                revenueId)), 400)).contains("inside itself");
        assertThat(put(admin, "/api/glossary/domains/" + financeId, Map.of("name", name, "key", "other")))
                .hasStatus(400);
        JsonNode updated = body(put(admin, "/api/glossary/domains/" + financeId, Map.of("name", name,
                "description", "All about money")), 200);
        assertThat(updated.get("description").asString()).isEqualTo("All about money");
        assertThat(updated.get("childCount").asLong()).isEqualTo(1);

        JsonNode list = body(get(admin, "/api/glossary/domains"), 200);
        assertThat(list.toString()).contains(name);
        assertThat(body(get(admin, "/api/glossary/domains/" + revenueId), 200).get("name").asString())
                .isEqualTo("Revenue");
        assertThat(get(admin, "/api/glossary/domains/999999")).hasStatus(404);

        long term = createTerm(admin, unique("Bookings"), "domainId", revenueId).get("id").asLong();
        assertThat(detail(delete(admin, "/api/glossary/domains/" + revenueId), 409)).contains("1 term(s)");
        assertThat(delete(admin, "/api/glossary/domains/" + financeId)).hasStatus(409);
        assertThat(delete(admin, TERMS + "/" + term)).hasStatus(204);
        assertThat(delete(admin, "/api/glossary/domains/" + revenueId)).hasStatus(204);
        assertThat(delete(admin, "/api/glossary/domains/" + financeId)).hasStatus(204);
        assertThat(countAudit("GLOSSARY_DOMAIN_DELETED", financeId)).isEqualTo(1);
        assertThat(countAudit("GLOSSARY_DOMAIN_UPDATED", financeId)).isEqualTo(1);
    }

    @Test
    void termsAreCreatedEditedListedAndDeletedWhileDraft() {
        String name = unique("Net Revenue");
        long owner = userId(admin);
        JsonNode term = createTerm(admin, name, "synonyms", List.of("Turnover", "turnover", "Sales"),
                "ownerId", owner, "certified", true, "comment", "First cut");
        long id = term.get("id").asLong();
        assertThat(term.get("key").asString()).isEqualTo(GlossaryText.key(null, name));
        assertThat(term.get("status").asString()).isEqualTo("DRAFT");
        assertThat(term.get("version").asInt()).isEqualTo(1);
        assertThat(term.get("synonyms")).hasSize(2);
        assertThat(term.get("certified").asBoolean()).as("only approved terms are certified").isFalse();
        assertThat(term.get("certificationRequested").asBoolean()).isTrue();
        assertThat(term.get("owner").get("id").asLong()).isEqualTo(owner);
        assertThat(term.get("mappings")).isEmpty();
        assertThat(countAudit("GLOSSARY_TERM_CREATED", id)).isEqualTo(1);

        // A second term with the same derived key gets a suffix; the same name is refused.
        assertThat(post(admin, TERMS, Map.of("name", name.toUpperCase(), "definition", "x"))).hasStatus(409);
        JsonNode twin = createTerm(admin, name + "!");
        assertThat(twin.get("key").asString()).isEqualTo(term.get("key").asString() + "_2");
        assertThat(post(admin, TERMS, Map.of("name", "x", "definition", "x", "key", term.get("key").asString())))
                .hasStatus(409);
        assertThat(post(admin, TERMS, Map.of("name", "x"))).hasStatus(400);
        assertThat(post(admin, TERMS, Map.of("name", "x", "definition", "x", "domainId", 999999))).hasStatus(400);
        assertThat(post(admin, TERMS, Map.of("name", "x", "definition", "x", "ownerId", 999999))).hasStatus(400);

        JsonNode edited = body(put(admin, TERMS + "/" + id, Map.of("name", name, "definition", "Income from sales",
                "expectedVersion", 1)), 200);
        assertThat(edited.get("definition").asString()).isEqualTo("Income from sales");
        assertThat(edited.get("version").asInt()).isEqualTo(2);
        assertThat(edited.get("certificationRequested").asBoolean()).as("left out: kept").isTrue();
        assertThat(detail(put(admin, TERMS + "/" + id, Map.of("name", name, "definition", "x",
                "expectedVersion", 1)), 409)).contains("version 2");
        assertThat(put(admin, TERMS + "/" + id, Map.of("name", name, "definition", "x", "key", "changed")))
                .hasStatus(400);
        assertThat(put(admin, TERMS + "/" + id, Map.of("name", twin.get("name").asString(), "definition", "x")))
                .hasStatus(409);
        assertThat(put(admin, TERMS + "/999999", Map.of("name", "x", "definition", "x"))).hasStatus(404);
        assertThat(get(admin, TERMS + "/999999")).hasStatus(404);

        JsonNode page = body(get(admin, TERMS + "?q=turnover&size=5"), 200);
        assertThat(page.get("items").toString()).contains(name);
        assertThat(page.get("size").asInt()).isEqualTo(5);
        assertThat(body(get(admin, TERMS + "?q=" + name.split("_")[1] + "&status=DRAFT"), 200).get("total")
                .asLong()).isEqualTo(2);
        assertThat(body(get(admin, TERMS + "?q=" + name.split("_")[1] + "&status=APPROVED"), 200).get("total")
                .asLong()).isZero();
        assertThat(get(admin, TERMS + "?size=500")).hasStatus(400);
        assertThat(get(admin, TERMS + "?mappedId=5")).hasStatus(400);

        assertThat(delete(admin, TERMS + "/" + id)).hasStatus(204);
        assertThat(get(admin, TERMS + "/" + id)).hasStatus(404);
        assertThat(countAudit("GLOSSARY_TERM_DELETED", id)).isEqualTo(1);
    }

    @Test
    void searchFindsTermsByNameSynonymAndTypoAndFiltersByDomainTree() {
        String word = unique("zephyrmetric").replace("_", "");
        long parent = id(post(admin, "/api/glossary/domains", Map.of("name", unique("Ops"))), 201);
        long child = id(post(admin, "/api/glossary/domains", Map.of("name", unique("Logistics"), "parentId",
                parent)), 201);
        long inChild = createTerm(admin, word + " rate", "domainId", child).get("id").asLong();
        long bySynonym = createTerm(admin, unique("Other"), "synonyms", List.of(word + " ratio")).get("id")
                .asLong();

        JsonNode byWord = body(get(admin, TERMS + "?q=" + word), 200);
        assertThat(byWord.get("total").asLong()).isEqualTo(2);
        assertThat(byWord.get("items").get(0).get("id").asLong()).isIn(inChild, bySynonym);
        assertThat(search(word + " ratio").get("items").get(0).get("id").asLong()).isEqualTo(bySynonym);
        String typo = word.substring(0, word.length() - 1) + "x rate";
        assertThat(search(typo).get("items").toString()).contains("\"id\":" + inChild);
        assertThat(body(get(admin, TERMS + "?domainId=" + parent), 200).get("items").get(0).get("id").asLong())
                .as("sub-domains are included").isEqualTo(inChild);
        JsonNode summary = body(get(admin, TERMS + "?domainId=" + child), 200).get("items").get(0);
        assertThat(summary.get("domain").get("id").asLong()).isEqualTo(child);
        assertThat(summary.get("mappingCount").asLong()).isZero();
        assertThat(search("!!").get("total").asLong()).as("no usable words: no filter").isPositive();
    }

    @Test
    void theWorkflowEnforcesItsTransitionsAndKeepsEveryVersion() {
        long id = createTerm(admin, unique("Churn")).get("id").asLong();
        assertThat(act(admin, id, "approve", Map.of(), 409).get("detail").asString()).contains("DRAFT");
        assertThat(act(admin, id, "deprecate", Map.of(), 409).get("detail").asString()).contains("delete a draft");
        act(admin, id, "restore", Map.of(), 409);

        JsonNode submitted = act(admin, id, "submit", Map.of("comment", "Please review"), 200);
        assertThat(submitted.get("status").asString()).isEqualTo("IN_REVIEW");
        assertThat(submitted.get("submittedBy").asString()).isEqualTo("admin");
        act(admin, id, "submit", Map.of(), 409);
        assertThat(delete(admin, TERMS + "/" + id)).hasStatus(409);
        assertThat(act(admin, id, "reject", Map.of(), 400).get("detail").asString()).contains("comment");

        JsonNode rejected = act(admin, id, "reject", Map.of("comment", "Too vague"), 200);
        assertThat(rejected.get("status").asString()).isEqualTo("DRAFT");
        assertThat(rejected.get("reviewComment").asString()).isEqualTo("Too vague");
        act(admin, id, "submit", Map.of(), 200);
        JsonNode approved = act(admin, id, "approve", Map.of(), 200);
        assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
        assertThat(approved.get("approvedBy").asString()).isEqualTo("admin");
        assertThat(approved.get("approvedAt").isNull()).isFalse();
        assertThat(approved.get("reviewComment").isNull()).isTrue();
        assertThat(delete(admin, TERMS + "/" + id)).hasStatus(409);

        long other = approvedTerm(unique("Attrition"));
        long draft = createTerm(admin, unique("Draft")).get("id").asLong();
        assertThat(act(admin, id, "deprecate", Map.of("replacementTermId", id), 400).get("detail").asString())
                .contains("itself");
        act(admin, id, "deprecate", Map.of("replacementTermId", draft), 409);
        act(admin, id, "deprecate", Map.of("replacementTermId", 999999), 400);
        JsonNode deprecated = act(admin, id, "deprecate", Map.of("replacementTermId", other, "comment", "Merged"),
                200);
        assertThat(deprecated.get("status").asString()).isEqualTo("DEPRECATED");
        assertThat(deprecated.get("replacement").get("id").asLong()).isEqualTo(other);
        assertThat(deprecated.get("reviewComment").asString()).isEqualTo("Merged");
        assertThat(body(get(admin, TERMS + "/" + other), 200).get("replaces").get(0).get("id").asLong())
                .isEqualTo(id);
        assertThat(put(admin, TERMS + "/" + id, Map.of("name", "x", "definition", "y"))).hasStatus(409);
        assertThat(post(admin, TERMS + "/" + id + "/synonyms", Map.of("synonym", "x"))).hasStatus(409);

        JsonNode restored = act(admin, id, "restore", null, 200);
        assertThat(restored.get("status").asString()).isEqualTo("APPROVED");
        assertThat(restored.get("replacement").isNull()).isTrue();

        JsonNode versions = body(get(admin, TERMS + "/" + id + "/versions"), 200);
        assertThat(versions).extracting(v -> v.get("changeType").asString()).containsExactly("RESTORED", "DEPRECATED",
                "APPROVED", "SUBMITTED", "REJECTED", "SUBMITTED", "CREATED");
        assertThat(versions.get(0).get("version").asInt()).isEqualTo(7);
        assertThat(versions.get(1).get("comment").asString()).isEqualTo("Merged");
        assertThat(versions.get(1).get("snapshot").get("replacement").asString()).isNotBlank();
        assertThat(versions.get(5).get("comment").asString()).isEqualTo("Please review");
        assertThat(versions.get(0).get("author").asString()).isEqualTo("admin");
        assertThat(get(admin, TERMS + "/999999/versions")).hasStatus(404);
        assertThat(countAudit("GLOSSARY_TERM_APPROVED", id)).isEqualTo(1);
        assertThat(countAudit("GLOSSARY_TERM_DEPRECATED", id)).isEqualTo(1);
        assertThat(countAudit("GLOSSARY_TERM_RESTORED", id)).isEqualTo(1);
        assertThat(countAudit("GLOSSARY_TERM_REJECTED", id)).isEqualTo(1);
    }

    @Test
    void editingAnApprovedTermKeepsTheApprovedTextLiveUntilTheRevisionIsApproved() {
        String name = unique("Gross Margin");
        long domain = id(post(admin, "/api/glossary/domains", Map.of("name", unique("Profit"))), 201);
        long id = approvedTerm(name, "certified", true);
        assertThat(body(get(admin, TERMS + "/" + id), 200).get("certified").asBoolean()).isTrue();

        JsonNode pending = body(put(admin, TERMS + "/" + id, Map.of("name", name, "definition", "Revenue minus COGS",
                "domainId", domain, "ownerId", userId(admin), "comment", "Clearer")), 200);
        assertThat(pending.get("status").asString()).isEqualTo("APPROVED");
        assertThat(pending.get("definition").asString()).isEqualTo("Definition of " + name);
        JsonNode revision = pending.get("pendingRevision");
        assertThat(revision.get("definition").asString()).isEqualTo("Revenue minus COGS");
        assertThat(revision.get("status").asString()).isEqualTo("DRAFT");
        assertThat(revision.get("domain").get("id").asLong()).isEqualTo(domain);
        assertThat(revision.get("owner").get("username").asString()).isEqualTo("admin");
        assertThat(revision.get("certified").asBoolean()).isTrue();
        assertThat(revision.get("updatedBy").asString()).isEqualTo("admin");
        assertThat(body(get(admin, TERMS + "?q=" + name.split("_")[1]), 200).get("items").get(0)
                .get("hasPendingRevision").asBoolean()).isTrue();

        act(admin, id, "approve", Map.of(), 409);
        assertThat(act(admin, id, "submit", Map.of(), 200).get("pendingRevision").get("status").asString())
                .isEqualTo("IN_REVIEW");
        JsonNode rejected = act(admin, id, "reject", Map.of("comment", "Say which COGS"), 200);
        assertThat(rejected.get("pendingRevision").get("status").asString()).isEqualTo("DRAFT");
        assertThat(rejected.get("status").asString()).isEqualTo("APPROVED");
        act(admin, id, "submit", Map.of(), 200);

        JsonNode live = act(admin, id, "approve", Map.of("comment", "Good"), 200);
        assertThat(live.get("definition").asString()).isEqualTo("Revenue minus COGS");
        assertThat(live.get("domain").get("id").asLong()).isEqualTo(domain);
        assertThat(live.get("pendingRevision").isNull()).isTrue();
        assertThat(live.get("status").asString()).isEqualTo("APPROVED");

        // A revision can also be thrown away; the approved text stays.
        put(admin, TERMS + "/" + id, Map.of("name", name, "definition", "Something else"));
        JsonNode discarded = body(delete(admin, TERMS + "/" + id + "/revision"), 200);
        assertThat(discarded.get("pendingRevision").isNull()).isTrue();
        assertThat(discarded.get("definition").asString()).isEqualTo("Revenue minus COGS");
        assertThat(delete(admin, TERMS + "/" + id + "/revision")).hasStatus(404);

        // A revision may not take a name another live term has; deprecating drops a pending revision.
        String taken = body(get(admin, TERMS + "/" + approvedTerm(unique("Taken"))), 200).get("name").asString();
        assertThat(put(admin, TERMS + "/" + id, Map.of("name", taken, "definition", "x"))).hasStatus(409);
        put(admin, TERMS + "/" + id, Map.of("name", name, "definition", "Pending"));
        assertThat(act(admin, id, "deprecate", Map.of(), 200).get("pendingRevision").isNull()).isTrue();

        JsonNode versions = body(get(admin, TERMS + "/" + id + "/versions"), 200);
        assertThat(versions).extracting(v -> v.get("changeType").asString()).contains("REVISION_SAVED",
                "REVISION_SUBMITTED", "REVISION_REJECTED", "REVISION_APPROVED", "REVISION_DISCARDED");
        assertThat(countAudit("GLOSSARY_TERM_REVISION_APPROVED", id)).isEqualTo(1);
        assertThat(countAudit("GLOSSARY_TERM_REVISION_SAVED", id)).isEqualTo(3);
    }

    @Test
    void aRevisionWhoseDomainWasDeletedCannotBeApproved() {
        long domain = id(post(admin, "/api/glossary/domains", Map.of("name", unique("Gone"))), 201);
        String name = unique("Fleeting");
        long id = approvedTerm(name);
        put(admin, TERMS + "/" + id, Map.of("name", name, "definition", "New", "domainId", domain));
        act(admin, id, "submit", Map.of(), 200);
        assertThat(delete(admin, "/api/glossary/domains/" + domain)).hasStatus(204);
        assertThat(act(admin, id, "approve", Map.of(), 409).get("detail").asString()).contains("domain");
    }

    @Test
    void restoringFailsWhenAnotherLiveTermTookTheName() {
        String name = unique("Lifetime Value");
        long old = approvedTerm(name);
        act(admin, old, "deprecate", Map.of(), 200);
        long replacement = approvedTerm(name);
        assertThat(replacement).isNotEqualTo(old);
        assertThat(act(admin, old, "restore", Map.of(), 409).get("detail").asString()).contains(name);
    }

    @Test
    void synonymsAreAddedAndRemovedCaseInsensitively() {
        long id = approvedTerm(unique("Customer"));
        JsonNode added = body(post(admin, TERMS + "/" + id + "/synonyms", Map.of("synonym", "Client")), 200);
        assertThat(added.get("synonyms").get(0).get("synonym").asString()).isEqualTo("Client");
        assertThat(added.get("status").asString()).as("synonyms apply directly").isEqualTo("APPROVED");
        assertThat(post(admin, TERMS + "/" + id + "/synonyms", Map.of("synonym", "CLIENT"))).hasStatus(409);
        assertThat(post(admin, TERMS + "/" + id + "/synonyms", Map.of("synonym", " "))).hasStatus(400);
        assertThat(post(admin, TERMS + "/" + id + "/synonyms", Map.of())).hasStatus(400);
        long synonymId = added.get("synonyms").get(0).get("id").asLong();
        assertThat(body(delete(admin, TERMS + "/" + id + "/synonyms/" + synonymId), 200).get("synonyms")).isEmpty();
        assertThat(delete(admin, TERMS + "/" + id + "/synonyms/" + synonymId)).hasStatus(404);
        assertThat(countAudit("GLOSSARY_SYNONYM_ADDED", id)).isEqualTo(1);
        assertThat(countAudit("GLOSSARY_SYNONYM_REMOVED", id)).isEqualTo(1);

        for (int i = 0; i < GlossaryText.MAX_SYNONYMS; i++) {
            post(admin, TERMS + "/" + id + "/synonyms", Map.of("synonym", "s" + i));
        }
        assertThat(detail(post(admin, TERMS + "/" + id + "/synonyms", Map.of("synonym", "one more")), 409))
                .contains("at most");
        assertThat(post(admin, TERMS, Map.of("name", unique("Many"), "definition", "x", "synonyms",
                java.util.stream.IntStream.range(0, 51).mapToObj(i -> "s" + i).toList()))).hasStatus(400);
    }

    @Test
    void readersReadStewardsWriteAndViewersAreKeptOut() {
        long id = approvedTerm(unique("Readable"));
        MockHttpSession analyst = member(null, "ANALYST");
        MockHttpSession auditor = member(null, "AUDITOR");
        MockHttpSession developer = member(null, "BI_DEVELOPER");
        MockHttpSession viewer = member(null, "VIEWER");
        MockHttpSession steward = member(null, "DATA_STEWARD");
        MockHttpSession dataAdmin = member(null, "DATA_ADMIN");

        for (MockHttpSession reader : List.of(analyst, auditor, developer, steward)) {
            assertThat(get(reader, TERMS + "/" + id)).hasStatusOk();
            assertThat(get(reader, TERMS)).hasStatusOk();
            assertThat(get(reader, "/api/glossary/domains")).hasStatusOk();
            assertThat(get(reader, "/api/glossary/mappings?type=TABLE&id=" + tableId("sales", "customer")))
                    .hasStatusOk();
        }
        assertThat(get(viewer, TERMS)).hasStatus(403);
        assertThat(get(viewer, TERMS + "/" + id)).hasStatus(403);
        assertThat(get(viewer, "/api/glossary/domains")).hasStatus(403);
        assertThat(get(viewer, "/api/glossary/mappings?type=TABLE&id=1")).hasStatus(403);

        for (MockHttpSession reader : List.of(analyst, auditor, developer)) {
            assertThat(post(reader, TERMS, Map.of("name", unique("No"), "definition", "x"))).hasStatus(403);
            assertThat(post(reader, TERMS + "/" + id + "/deprecate", Map.of())).hasStatus(403);
            assertThat(post(reader, TERMS + "/" + id + "/synonyms", Map.of("synonym", "x"))).hasStatus(403);
            assertThat(post(reader, "/api/glossary/domains", Map.of("name", unique("No")))).hasStatus(403);
            assertThat(post(reader, TERMS + "/" + id + "/ai-draft", Map.of())).hasStatus(403);
        }

        for (MockHttpSession writer : List.of(steward, dataAdmin)) {
            long term = body(post(writer, TERMS, Map.of("name", unique("Stewarded"), "definition", "x")), 201)
                    .get("id").asLong();
            act(writer, term, "submit", Map.of(), 200);
            assertThat(act(writer, term, "approve", Map.of(), 200).get("approvedBy").asString()).startsWith("u_");
            assertThat(post(writer, "/api/glossary/domains", Map.of("name", unique("Area")))).hasStatus(201);
        }
    }

    @Test
    void submittersCannotApproveTheirOwnWorkWhenFourEyesAreRequired() {
        MockHttpSession steward = member(null, "DATA_STEWARD");
        long id = body(post(steward, TERMS, Map.of("name", unique("FourEyes"), "definition", "x")), 201).get("id")
                .asLong();
        act(steward, id, "submit", Map.of(), 200);
        ReflectionTestUtils.setField((Object) AopTestUtils.getTargetObject(reviewService), "requireDifferentApprover", true);
        try {
            assertThat(act(steward, id, "approve", Map.of(), 403).get("detail").asString())
                    .contains("other than the submitter");
            assertThat(act(admin, id, "approve", Map.of(), 200).get("status").asString()).isEqualTo("APPROVED");
        } finally {
            ReflectionTestUtils.setField((Object) AopTestUtils.getTargetObject(reviewService), "requireDifferentApprover", false);
        }
    }

    @Test
    void aiDraftsAnswer503WhileTheAssistantIsOff() {
        long id = createTerm(admin, unique("Offline")).get("id").asLong();
        assertThat(detail(post(admin, TERMS + "/" + id + "/ai-draft", Map.of()), 503)).contains("not configured");
        assertThat(body(get(admin, TERMS + "/" + id), 200).get("status").asString()).isEqualTo("DRAFT");
    }
}
