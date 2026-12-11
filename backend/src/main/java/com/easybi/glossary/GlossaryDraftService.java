package com.easybi.glossary;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.PromptData;
import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.audit.AuditService;
import com.easybi.glossary.GlossaryApi.AiDraft;
import com.easybi.glossary.GlossaryApi.MappingView;
import com.easybi.glossary.GlossaryApi.SynonymView;
import com.easybi.glossary.TermRepository.TermRow;
import com.easybi.identity.AppUser;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI drafts of a term's definition and synonyms. A draft is only returned to the steward, who may copy it into an
 * edit: nothing is saved, and AI never submits or approves anything (the term's status never changes). Only names,
 * the current text and the labels of mapped objects are sent; never data values.
 */
@Service
public class GlossaryDraftService {

    static final int MAX_DEFINITION = 2000;
    static final int MAX_SYNONYMS = 10;
    static final int MAX_SYNONYM = 100;
    static final int MAX_MAPPINGS_SENT = 30;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "definition", Map.of("type", "string"),
                    "synonyms", Map.of("type", "array", "items", Map.of("type", "string"))),
            "required", List.of("definition", "synonyms"));

    private static final String SYSTEM = """
            You help data stewards write a business glossary for a BI platform, for business users who do not read \
            SQL. Write a clear definition of the business term you are given: what it means, how it is usually \
            measured or identified, in one to four sentences (at most 600 characters). Base it on the term's name, \
            its domain, its current definition and the database objects it is mapped to; never invent specific \
            facts such as numbers or policies. Also suggest up to 5 synonyms or abbreviations business users may \
            use for the same concept (not the term itself, nor its existing synonyms).
            Answer with only this JSON object:
            {"definition": "<definition>", "synonyms": ["<synonym>", ...]}
            """;

    private final AiGateway ai;
    private final TermRepository terms;
    private final MappingRepository mappings;
    private final DomainRepository domains;
    private final AuditService audit;
    private final JsonMapper json;

    public GlossaryDraftService(AiGateway ai, TermRepository terms, MappingRepository mappings,
                                DomainRepository domains, AuditService audit, JsonMapper json) {
        this.ai = ai;
        this.terms = terms;
        this.mappings = mappings;
        this.domains = domains;
        this.audit = audit;
        this.json = json;
    }

    public AiDraft draft(AppUser user, long id) {
        ai.admit(user, Feature.GLOSSARY_DRAFT);
        TermRow row = terms.find(id).orElseThrow(TermService::notFound);
        List<String> synonyms = terms.synonyms(id).stream().map(SynonymView::synonym).toList();
        AiPrompt prompt = prompt(row, synonyms, mappings.forTerm(id, user));
        AiCompletion completion = ai.complete(user.username(), Feature.GLOSSARY_DRAFT, prompt, Map.of("termId", id));
        AiDraft draft = parse(id, completion, row.name(), synonyms);
        audit.record(user.username(), "GLOSSARY_TERM_AI_DRAFTED", "GLOSSARY_TERM", id, Map.of("key", row.key(),
                "synonyms", draft.synonyms().size()));
        return draft;
    }

    AiPrompt prompt(TermRow row, List<String> synonyms, List<MappingView> mapped) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("term", row.name());
        data.put("currentDefinition", PromptData.cap(row.definition(), 2000));
        if (row.domain() != null) {
            Map<String, Object> domain = new LinkedHashMap<>();
            domain.put("name", row.domain().name());
            domains.find(row.domain().id()).map(GlossaryApi.DomainView::description)
                    .ifPresent(d -> domain.put("description", PromptData.cap(d, 500)));
            data.put("domain", domain);
        }
        if (!synonyms.isEmpty()) {
            data.put("existingSynonyms", synonyms);
        }
        List<Map<String, String>> objects = mapped.stream().limit(MAX_MAPPINGS_SENT)
                .map(m -> Map.of("type", m.targetType().name(), "name", String.valueOf(m.label()))).toList();
        if (!objects.isEmpty()) {
            data.put("mappedTo", objects);
        }
        String message = "Draft the definition and synonyms of this glossary term.\n\n"
                + PromptData.block("term", data, json);
        return new AiPrompt(SYSTEM + "\n" + PromptData.RULES, List.of(AiPrompt.AiMessage.user(message)),
                "glossary_term_draft", SCHEMA);
    }

    /** Keeps a cleaned, capped definition and new, distinct synonyms; no definition at all is unreadable. */
    static AiDraft parse(long id, AiCompletion completion, String name, List<String> existing) {
        JsonNode answer = completion.json();
        if (answer == null || !answer.path("definition").isString()) {
            throw AiException.unreadable();
        }
        String definition = clean(answer.path("definition").asString(), MAX_DEFINITION);
        if (definition.isEmpty()) {
            throw AiException.unreadable();
        }
        Set<String> seen = new HashSet<>();
        seen.add(GlossaryText.normalize(name));
        existing.forEach(s -> seen.add(GlossaryText.normalize(s)));
        List<String> synonyms = new ArrayList<>();
        for (JsonNode item : answer.path("synonyms")) {
            if (!item.isString() || synonyms.size() >= MAX_SYNONYMS) {
                continue;
            }
            String synonym = clean(item.asString(), MAX_SYNONYM);
            if (!synonym.isEmpty() && seen.add(GlossaryText.normalize(synonym))) {
                synonyms.add(synonym);
            }
        }
        return new AiDraft(id, definition, List.copyOf(synonyms), completion.model());
    }

    /** One line of plain text without control characters, capped. */
    static String clean(String text, int max) {
        String cleaned = text.replaceAll("\\p{Cntrl}+", " ").replaceAll("\\s+", " ").trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max).trim();
    }
}
