package com.easybi.graph.relationship;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

/** The relationship registry's vocabulary (section 4.5, "Relationship provenance"). */
public final class RelationshipModel {

    private RelationshipModel() {
    }

    /** Seen from the source (referencing) side: MANY_TO_ONE means many source rows share one target row. */
    public enum Cardinality {
        MANY_TO_ONE, ONE_TO_ONE, ONE_TO_MANY, MANY_TO_MANY;

        /** The same join seen from the other side. */
        public Cardinality reversed() {
            return switch (this) {
                case MANY_TO_ONE -> ONE_TO_MANY;
                case ONE_TO_MANY -> MANY_TO_ONE;
                default -> this;
            };
        }
    }

    public enum Method { DATABASE_CONSTRAINT, VIEW_LINEAGE, NAME_INFERENCE, VALUE_PROFILE, AI_SUGGESTION, HUMAN_DEFINED }

    public enum State { VERIFIED, PENDING_REVIEW, REJECTED, INFERRED }

    /** One side of a join: a catalog table and its columns, in pairing order. */
    public record Endpoint(long tableId, String canonicalId, String schema, String table, List<String> columns,
                           boolean active) {
        public Endpoint {
            columns = List.copyOf(columns);
        }
    }

    public record Relationship(long id, String key, String connectionKey, Endpoint source, Endpoint target,
                               Cardinality cardinality, Method method, double confidence, State state,
                               JsonNode evidence, String constraintName, String note, String reviewedBy,
                               OffsetDateTime reviewedAt, String createdBy, OffsetDateTime createdAt,
                               OffsetDateTime updatedAt) {

        /** Both tables still exist in the source. */
        public boolean active() {
            return source.active() && target.active();
        }
    }

    /** The identity of a join whatever its direction: the same columns joined either way give the same value. */
    public static String signature(String sourceCanonicalId, List<String> sourceColumns, String targetCanonicalId,
                                   List<String> targetColumns) {
        String a = sourceCanonicalId + "(" + String.join(",", sourceColumns) + ")";
        String b = targetCanonicalId + "(" + String.join(",", targetColumns) + ")";
        return sha256(a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a);
    }

    /** A stable, readable key: {@code rel.<table>.<column>.<target>.<hash>}, at most 80 characters. */
    public static String key(String sourceTable, List<String> sourceColumns, String targetTable, String signature) {
        return "rel." + slug(sourceTable) + "." + slug(sourceColumns.getFirst()) + "." + slug(targetTable) + "."
                + signature.substring(0, 10);
    }

    static String slug(String name) {
        String s = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]+", "_").replaceAll("^_+|_+$", "");
        if (s.isEmpty()) {
            s = "x";
        }
        return s.length() <= 20 ? s : s.substring(0, 20);
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
