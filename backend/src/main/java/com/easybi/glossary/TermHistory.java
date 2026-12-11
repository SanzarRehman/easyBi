package com.easybi.glossary;

import com.easybi.glossary.GlossaryApi.ChangeType;
import com.easybi.glossary.GlossaryApi.MappingView;
import com.easybi.glossary.GlossaryApi.SynonymView;
import com.easybi.glossary.GlossaryApi.TermStatus;
import com.easybi.glossary.GlossaryApi.VersionView;
import com.easybi.glossary.TermRepository.TermRow;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The version history of terms (SEM-12): after every change the term gets the next version number and its whole
 * state (content, synonyms, mappings, pending revision) is stored with the author and an optional comment.
 */
@Component
class TermHistory {

    private final JdbcClient jdbc;
    private final TermRepository terms;
    private final MappingRepository mappings;
    private final JsonMapper json;

    TermHistory(JdbcClient jdbc, TermRepository terms, MappingRepository mappings, JsonMapper json) {
        this.jdbc = jdbc;
        this.terms = terms;
        this.mappings = mappings;
        this.json = json;
    }

    /** Records the current state of a term as a new version; returns the version number. */
    int record(long termId, ChangeType change, String comment, long authorId) {
        int version = terms.nextVersion(termId, authorId);
        save(termId, version, change, comment, authorId);
        return version;
    }

    /** Records the first version of a new term. */
    void recordCreated(long termId, String comment, long authorId) {
        save(termId, 1, ChangeType.CREATED, comment, authorId);
    }

    private void save(long termId, int version, ChangeType change, String comment, long authorId) {
        TermRow row = terms.find(termId).orElseThrow();
        jdbc.sql("""
                        insert into glossary_term_version (term_id, version, change_type, status, snapshot, comment,
                                                           author_id)
                        values (?, ?, ?, ?, cast(? as jsonb), ?, ?)""")
                .params(termId, version, change.name(), row.status().name(),
                        json.writeValueAsString(snapshot(row)), comment, authorId)
                .update();
    }

    Map<String, Object> snapshot(TermRow row) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("key", row.key());
        snapshot.put("name", row.name());
        snapshot.put("definition", row.definition());
        snapshot.put("status", row.status().name());
        snapshot.put("domain", row.domain() == null ? null : row.domain().key());
        snapshot.put("owner", row.owner() == null ? null : row.owner().username());
        snapshot.put("certified", row.certified());
        snapshot.put("synonyms", terms.synonyms(row.id()).stream().map(SynonymView::synonym).toList());
        snapshot.put("mappings", mappings.forTerm(row.id(), null).stream().map(TermHistory::mapping).toList());
        snapshot.put("replacement", row.replacement() == null ? null : row.replacement().key());
        if (row.pendingRevision() != null) {
            Map<String, Object> revision = new LinkedHashMap<>();
            revision.put("status", row.revisionStatus().name());
            revision.put("content", json.readTree(row.pendingRevision()));
            snapshot.put("pendingRevision", revision);
        }
        if (row.reviewComment() != null) {
            snapshot.put("reviewComment", row.reviewComment());
        }
        return snapshot;
    }

    private static Map<String, Object> mapping(MappingView m) {
        Map<String, Object> mapping = new LinkedHashMap<>();
        mapping.put("targetType", m.targetType().name());
        if (m.canonicalId() != null) {
            mapping.put("canonicalId", m.canonicalId());
        }
        if (m.datasetId() != null) {
            mapping.put("datasetId", m.datasetId());
        }
        if (m.field() != null) {
            mapping.put("field", m.field());
        }
        return mapping;
    }

    List<VersionView> versions(long termId) {
        return jdbc.sql("""
                        select v.version, v.change_type, v.status, v.comment, u.username, v.created_at,
                               v.snapshot::text as snapshot
                        from glossary_term_version v join app_user u on u.id = v.author_id
                        where v.term_id = ? order by v.version desc""")
                .param(termId)
                .query((rs, i) -> new VersionView(rs.getInt("version"), ChangeType.valueOf(rs.getString("change_type")),
                        TermStatus.valueOf(rs.getString("status")), rs.getString("comment"), rs.getString("username"),
                        rs.getObject("created_at", OffsetDateTime.class), json.readTree(rs.getString("snapshot"))))
                .list();
    }
}
