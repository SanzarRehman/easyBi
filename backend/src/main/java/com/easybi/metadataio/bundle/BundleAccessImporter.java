package com.easybi.metadataio.bundle;

import com.easybi.access.AccessAttributeService;
import com.easybi.access.AccessAttributeService.AttributeRequest;
import com.easybi.access.AccessPolicyService;
import com.easybi.access.AccessPolicyService.ColumnPolicyRequest;
import com.easybi.access.AccessPolicyService.RowPolicyRequest;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.metadataio.CatalogRefs;
import com.easybi.metadataio.CatalogRefs.TableRef;
import com.easybi.metadataio.ImportRun;
import com.easybi.metadataio.ImportRun.Outcome;
import com.easybi.metadataio.bundle.BundleModel.Access;
import com.easybi.metadataio.bundle.BundleModel.Attribute;
import com.easybi.metadataio.bundle.BundleModel.ColumnPolicy;
import com.easybi.metadataio.bundle.BundleModel.RowPolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Imports the access section of a bundle: attributes by name, then row and column policies by table and column.
 * Policies are created or brought in line with the bundle; policies the bundle does not mention are left alone.
 */
@Service
class BundleAccessImporter {

    private final AccessAttributeService attributes;
    private final AccessPolicyService policies;
    private final CatalogRefs catalog;

    BundleAccessImporter(AccessAttributeService attributes, AccessPolicyService policies, CatalogRefs catalog) {
        this.attributes = attributes;
        this.policies = policies;
        this.catalog = catalog;
    }

    void run(ImportRun run, AppUser user, Access access) {
        int i = 0;
        for (Attribute a : nonNull(access.attributes())) {
            run.step("attributes", ++i, "ATTRIBUTE", a.name(), () -> attribute(user, a));
        }
        i = 0;
        for (RowPolicy p : nonNull(access.rowPolicies())) {
            run.step("rowPolicies", ++i, "ROW_POLICY", ref(p.connection(), p.schema(), p.table(), p.column())
                    + " by " + p.attribute(), () -> rowPolicy(user, p));
        }
        i = 0;
        for (ColumnPolicy p : nonNull(access.columnPolicies())) {
            run.step("columnPolicies", ++i, "COLUMN_POLICY", ref(p.connection(), p.schema(), p.table(), p.column()),
                    () -> columnPolicy(user, p));
        }
    }

    private Outcome attribute(AppUser user, Attribute a) {
        if (a.name() == null || a.name().isBlank()) {
            throw bad("An attribute needs a name");
        }
        AttributeRequest request = new AttributeRequest(a.name(), a.description(), a.sourceType(), a.claimPath(),
                a.valuePrefix());
        var current = attributes.list().stream().filter(x -> x.name().equals(a.name())).findFirst();
        if (current.isEmpty()) {
            attributes.create(user.username(), request);
            return Outcome.created();
        }
        var c = current.get();
        List<String> changes = new ArrayList<>();
        diff(changes, "description", blank(c.description()), blank(a.description()));
        diff(changes, "sourceType", c.sourceType(), a.sourceType());
        diff(changes, "claimPath", blank(c.claimPath()), blank(a.claimPath()));
        diff(changes, "valuePrefix", blank(c.valuePrefix()), blank(a.valuePrefix()));
        if (!changes.isEmpty()) {
            attributes.update(user.username(), c.id(), request);
        }
        return Outcome.of(false, changes);
    }

    private Outcome rowPolicy(AppUser user, RowPolicy p) {
        TableRef table = catalog.requireTable(p.connection(), p.schema(), p.table());
        long attributeId = attributes.list().stream().filter(x -> x.name().equals(p.attribute())).findFirst()
                .orElseThrow(() -> bad("No attribute named '" + p.attribute() + "'")).id();
        boolean enabled = p.enabled() == null || p.enabled();
        Set<Role> exempt = p.exemptRoles() == null ? Set.of() : p.exemptRoles();
        RowPolicyRequest request = new RowPolicyRequest(table.id(), p.column(), attributeId, exempt, enabled,
                p.description());
        var current = policies.rowPolicies(table.id()).stream()
                .filter(x -> x.column().equals(p.column()) && x.attributeId() == attributeId).findFirst();
        if (current.isEmpty()) {
            policies.createRowPolicy(user.username(), request);
            return Outcome.created();
        }
        var c = current.get();
        List<String> changes = new ArrayList<>();
        diff(changes, "exemptRoles", c.exemptRoles(), exempt);
        diff(changes, "enabled", c.enabled(), enabled);
        diff(changes, "description", blank(c.description()), blank(p.description()));
        if (!changes.isEmpty()) {
            policies.updateRowPolicy(user.username(), c.id(), request);
        }
        return Outcome.of(false, changes);
    }

    private Outcome columnPolicy(AppUser user, ColumnPolicy p) {
        TableRef table = catalog.requireTable(p.connection(), p.schema(), p.table());
        if (p.action() == null) {
            throw bad("A column policy needs an action (HIDE, MASK_FULL or MASK_LAST4)");
        }
        boolean enabled = p.enabled() == null || p.enabled();
        Set<Role> exempt = p.exemptRoles() == null ? Set.of() : p.exemptRoles();
        ColumnPolicyRequest request = new ColumnPolicyRequest(table.id(), p.column(), p.action(), exempt, enabled,
                p.description());
        var current = policies.columnPolicies(table.id()).stream()
                .filter(x -> x.column().equals(p.column())).findFirst();
        if (current.isEmpty()) {
            policies.createColumnPolicy(user.username(), request);
            return Outcome.created();
        }
        var c = current.get();
        List<String> changes = new ArrayList<>();
        diff(changes, "action", c.action(), p.action());
        diff(changes, "exemptRoles", c.exemptRoles(), exempt);
        diff(changes, "enabled", c.enabled(), enabled);
        diff(changes, "description", blank(c.description()), blank(p.description()));
        if (!changes.isEmpty()) {
            policies.updateColumnPolicy(user.username(), c.id(), request);
        }
        return Outcome.of(false, changes);
    }

    static String ref(String connection, String schema, String table, String column) {
        return connection + "/" + schema + "." + table + (column == null ? "" : "." + column);
    }

    static void diff(List<String> changes, String field, Object current, Object wanted) {
        if (!Objects.equals(current, wanted)) {
            changes.add(field);
        }
    }

    static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static <T> List<T> nonNull(List<T> list) {
        return list == null ? List.of() : list;
    }

    static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
