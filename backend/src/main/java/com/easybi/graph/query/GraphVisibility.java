package com.easybi.graph.query;

import com.easybi.graph.query.GraphApi.NodeView;
import com.easybi.graph.sync.GraphModel.Labels;
import com.easybi.identity.AppUser;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Which graph nodes the caller may see. Catalog objects are visible to every catalog reader (only they reach the
 * graph API). Datasets, reports and dashboards follow the same rules as their own APIs: a member of the workspace
 * sees published content; contributors and administrators also see drafts; platform administrators see all.
 */
@Component
public class GraphVisibility {

    private final JdbcClient jdbc;
    private final WorkspaceAccess access;

    public GraphVisibility(JdbcClient jdbc, WorkspaceAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    private record Content(long workspaceId, boolean published) {
    }

    /** The uids of the nodes the user may see. */
    public Set<String> visible(AppUser user, Collection<NodeView> nodes) {
        Map<String, List<Long>> ids = new HashMap<>();
        Set<String> visible = new HashSet<>();
        for (NodeView n : nodes) {
            if (isContent(n.kind())) {
                if (n.id() != null) {
                    ids.computeIfAbsent(n.kind(), k -> new ArrayList<>()).add(n.id());
                }
            } else {
                visible.add(n.uid());
            }
        }
        Map<Long, Optional<MemberRole>> roles = new HashMap<>();
        for (NodeView n : nodes) {
            if (!isContent(n.kind()) || n.id() == null) {
                continue;
            }
            Content c = content(n.kind(), ids.get(n.kind())).get(n.id());
            if (c == null) {
                continue;
            }
            Optional<MemberRole> role = roles.computeIfAbsent(c.workspaceId(), w -> access.roleIn(user, w));
            if (role.isPresent() && (c.published() || WorkspaceAccess.canEdit(role.get()))) {
                visible.add(n.uid());
            }
        }
        return visible;
    }

    private final Map<String, String> queries = Map.of(
            Labels.DATASET, "select id, workspace_id, status = 'PUBLISHED' as published from bi_dataset",
            Labels.REPORT, "select id, workspace_id, published_version_id is not null as published from bi_report",
            Labels.DASHBOARD,
            "select id, workspace_id, published_version_id is not null as published from bi_dashboard");

    private Map<Long, Content> content(String kind, List<Long> ids) {
        Map<Long, Content> result = new HashMap<>();
        for (int i = 0; i < ids.size(); i += 1000) {
            jdbc.sql(queries.get(kind) + " where id in (:ids)")
                    .param("ids", ids.subList(i, Math.min(ids.size(), i + 1000)))
                    .query(rs -> {
                        result.put(rs.getLong("id"), new Content(rs.getLong("workspace_id"),
                                rs.getBoolean("published")));
                    });
        }
        return result;
    }

    static boolean isContent(String kind) {
        return Labels.DATASET.equals(kind) || Labels.REPORT.equals(kind) || Labels.DASHBOARD.equals(kind);
    }
}
