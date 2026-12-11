package com.easybi.access;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.UserRepository;
import com.easybi.identity.oidc.ClaimPaths;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * User attributes that decide data access (region, branch, department, ...), and where each one's values come
 * from: a claim in the user's identity-provider token, or values an administrator assigns in EasyBi.
 */
@Service
public class AccessAttributeService {

    public enum SourceType { CLAIM, MANUAL }

    public record Attribute(long id, String name, String description, SourceType sourceType, String claimPath,
                            String valuePrefix, OffsetDateTime updatedAt) {
    }

    public record AttributeRequest(String name, String description, SourceType sourceType, String claimPath,
                                   String valuePrefix) {
    }

    private static final int MAX_VALUES = 1000;

    private final JdbcClient jdbc;
    private final UserRepository users;
    private final JsonMapper json;
    private final AuditService audit;

    public AccessAttributeService(JdbcClient jdbc, UserRepository users, JsonMapper json, AuditService audit) {
        this.jdbc = jdbc;
        this.users = users;
        this.json = json;
        this.audit = audit;
    }

    public List<Attribute> list() {
        return jdbc.sql(SELECT + " order by name").query((rs, i) -> map(rs)).list();
    }

    public Attribute get(long id) {
        return jdbc.sql(SELECT + " where id = ?").param(id).query((rs, i) -> map(rs)).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Attribute not found"));
    }

    public long create(String actor, AttributeRequest request) {
        validate(request);
        try {
            long id = jdbc.sql("""
                            insert into security_attribute (name, description, source_type, claim_path, value_prefix,
                                                            created_by)
                            values (?, ?, ?, ?, ?, ?) returning id""")
                    .params(request.name(), blankToNull(request.description()), request.sourceType().name(),
                            claimPathFor(request), prefixFor(request), actor)
                    .query(Long.class).single();
            audit.record(actor, "ACCESS_ATTRIBUTE_CREATED", "ACCESS_ATTRIBUTE", id, describe(request));
            return id;
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "An attribute with that name already exists");
        }
    }

    public void update(String actor, long id, AttributeRequest request) {
        validate(request);
        Attribute before = get(id);
        if (!before.name().equals(request.name())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "An attribute cannot be renamed; create a new one");
        }
        jdbc.sql("""
                        update security_attribute set description = ?, source_type = ?, claim_path = ?,
                               value_prefix = ?, updated_at = now()
                        where id = ?""")
                .params(blankToNull(request.description()), request.sourceType().name(), claimPathFor(request),
                        prefixFor(request), id)
                .update();
        audit.record(actor, "ACCESS_ATTRIBUTE_CHANGED", "ACCESS_ATTRIBUTE", id, describe(request));
    }

    public void delete(String actor, long id) {
        Attribute attribute = get(id);
        try {
            jdbc.sql("delete from security_attribute where id = ?").param(id).update();
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(HttpStatus.CONFLICT, "Row policies still use this attribute; delete them first");
        }
        audit.record(actor, "ACCESS_ATTRIBUTE_DELETED", "ACCESS_ATTRIBUTE", id, Map.of("name", attribute.name()));
    }

    /** Values an administrator assigned to a user for a MANUAL attribute. */
    public List<String> manualValues(long userId, long attributeId) {
        return jdbc.sql("""
                        select value from user_attribute_value where user_id = ? and attribute_id = ? order by value""")
                .params(userId, attributeId).query(String.class).list();
    }

    @Transactional
    public void setManualValues(String actor, long userId, long attributeId, List<String> values) {
        Attribute attribute = get(attributeId);
        if (attribute.sourceType() != SourceType.MANUAL) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Values of '" + attribute.name() + "' come from the identity provider, not from EasyBi");
        }
        if (users.findById(userId).isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "User not found");
        }
        Set<String> clean = new LinkedHashSet<>();
        for (String value : values == null ? List.<String>of() : values) {
            if (value != null && !value.isBlank()) {
                if (value.length() > 500) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Attribute values are at most 500 characters");
                }
                clean.add(value.trim());
            }
        }
        if (clean.size() > MAX_VALUES) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "At most " + MAX_VALUES + " values per attribute");
        }
        List<String> before = manualValues(userId, attributeId);
        jdbc.sql("delete from user_attribute_value where user_id = ? and attribute_id = ?")
                .params(userId, attributeId).update();
        for (String value : clean) {
            jdbc.sql("insert into user_attribute_value (user_id, attribute_id, value) values (?, ?, ?)")
                    .params(userId, attributeId, value).update();
        }
        audit.record(actor, "USER_ACCESS_VALUES_CHANGED", "USER", userId,
                Map.of("attribute", attribute.name(), "from", before, "to", List.copyOf(clean)));
    }

    /**
     * Every attribute's values for a user, keyed by attribute id. CLAIM attributes read the claims stored at the
     * user's last sign-in; a user who never signed in through the provider simply has no values (and so sees no
     * rows where those values are required).
     */
    public Map<Long, List<String>> valuesFor(long userId) {
        Map<String, Object> claims = claimsOf(userId);
        Map<Long, List<String>> values = new HashMap<>();
        for (Attribute attribute : list()) {
            values.put(attribute.id(), attribute.sourceType() == SourceType.MANUAL
                    ? manualValues(userId, attribute.id())
                    : claimValues(claims, attribute.claimPath(), attribute.valuePrefix()));
        }
        return values;
    }

    static List<String> claimValues(Map<String, Object> claims, String path, String prefix) {
        List<String> values = new ArrayList<>();
        for (String raw : ClaimPaths.values(claims, path)) {
            if (prefix == null || prefix.isEmpty()) {
                values.add(raw);
            } else if (raw.startsWith(prefix) && raw.length() > prefix.length()) {
                values.add(raw.substring(prefix.length()));
            }
        }
        return values.stream().distinct().toList();
    }

    private Map<String, Object> claimsOf(long userId) {
        return users.idpClaimsJson(userId)
                .map(text -> json.readValue(text, new TypeReference<Map<String, Object>>() { }))
                .orElse(Map.of());
    }

    private static void validate(AttributeRequest r) {
        if (r.name() == null || !r.name().matches("[a-z][a-z0-9_]{0,59}")) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Attribute name must start with a letter and use only a-z, 0-9 and _ (max 60)");
        }
        if (r.sourceType() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose where the attribute's values come from");
        }
        if (r.sourceType() == SourceType.CLAIM && (r.claimPath() == null || r.claimPath().isBlank())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A claim attribute needs the claim name or path");
        }
        if (r.claimPath() != null && r.claimPath().length() > 200
                || r.valuePrefix() != null && r.valuePrefix().length() > 200
                || r.description() != null && r.description().length() > 500) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A field is too long");
        }
    }

    private static String claimPathFor(AttributeRequest r) {
        return r.sourceType() == SourceType.CLAIM ? r.claimPath().trim() : null;
    }

    private static String prefixFor(AttributeRequest r) {
        return r.sourceType() == SourceType.CLAIM ? blankToNull(r.valuePrefix()) : null;
    }

    private static Map<String, Object> describe(AttributeRequest r) {
        Map<String, Object> details = new HashMap<>();
        details.put("name", r.name());
        details.put("source", r.sourceType().name());
        if (r.claimPath() != null) {
            details.put("claimPath", r.claimPath());
        }
        if (r.valuePrefix() != null) {
            details.put("valuePrefix", r.valuePrefix());
        }
        return details;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static final String SELECT = """
            select id, name, description, source_type, claim_path, value_prefix, updated_at from security_attribute""";

    private static Attribute map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Attribute(rs.getLong("id"), rs.getString("name"), rs.getString("description"),
                SourceType.valueOf(rs.getString("source_type")), rs.getString("claim_path"),
                rs.getString("value_prefix"), rs.getObject("updated_at", OffsetDateTime.class));
    }
}
