package com.easybi.graph.sync;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The projected graph: nodes with a stable {@code uid} and one label, edges with a type. Labels and edge types become
 * part of Cypher text, so they must look like {@code CamelCase} / {@code UPPER_SNAKE} identifiers; everything else
 * travels as parameters.
 */
public final class GraphModel {

    private static final Pattern LABEL = Pattern.compile("[A-Z][A-Za-z0-9]{0,39}");
    private static final Pattern TYPE = Pattern.compile("[A-Z][A-Z0-9_]{0,39}");

    private GraphModel() {
    }

    /** Built-in node labels. Contributors may add their own (for example BusinessTerm). */
    public static final class Labels {
        public static final String DATABASE = "Database";
        public static final String SCHEMA = "Schema";
        public static final String TABLE = "Table";
        public static final String VIEW = "View";
        public static final String COLUMN = "Column";
        public static final String DATASET = "Dataset";
        public static final String REPORT = "Report";
        public static final String DASHBOARD = "Dashboard";

        private Labels() {
        }
    }

    /** Built-in edge types. */
    public static final class Edges {
        public static final String CONTAINS_SCHEMA = "CONTAINS_SCHEMA";
        public static final String CONTAINS_TABLE = "CONTAINS_TABLE";
        public static final String HAS_COLUMN = "HAS_COLUMN";
        public static final String REFERENCES = "REFERENCES";
        public static final String DERIVED_FROM = "DERIVED_FROM";
        public static final String USED_BY_DATASET = "USED_BY_DATASET";
        public static final String USED_BY_REPORT = "USED_BY_REPORT";
        public static final String CONTAINS_VISUAL = "CONTAINS_VISUAL";
        public static final String DEPENDS_ON = "DEPENDS_ON";

        private Edges() {
        }
    }

    /** Stable node ids. */
    public static final class Uids {
        private Uids() {
        }

        public static String database(String connectionKey) {
            return "db:" + connectionKey;
        }

        public static String schema(String canonicalId) {
            return "schema:" + canonicalId;
        }

        public static String table(String canonicalId) {
            return "table:" + canonicalId;
        }

        public static String column(String canonicalId) {
            return "column:" + canonicalId;
        }

        public static String dataset(long id) {
            return "dataset:" + id;
        }

        public static String report(long id) {
            return "report:" + id;
        }

        public static String dashboard(long id) {
            return "dashboard:" + id;
        }
    }

    /**
     * A node. {@code properties} hold only scalars, strings or lists of strings (Neo4j property types); {@code id}
     * (the platform id, when there is one), {@code name} and {@code type} are always set by the builder.
     */
    public record Node(String uid, String label, Map<String, Object> properties) {
        public Node {
            if (uid == null || uid.isBlank()) {
                throw new IllegalArgumentException("A graph node needs a uid");
            }
            if (!LABEL.matcher(label).matches()) {
                throw new IllegalArgumentException("Invalid graph label: " + label);
            }
            properties = properties == null ? Map.of() : new LinkedHashMap<>(properties);
        }
    }

    /** A directed edge between two node uids; {@code uid} identifies it within its type. */
    public record Edge(String type, String from, String to, String uid, Map<String, Object> properties) {
        public Edge {
            if (!TYPE.matcher(type).matches()) {
                throw new IllegalArgumentException("Invalid graph edge type: " + type);
            }
            uid = uid == null ? from + "|" + to : uid;
            properties = properties == null ? Map.of() : new LinkedHashMap<>(properties);
        }

        public Edge(String type, String from, String to) {
            this(type, from, to, null, null);
        }
    }

    /** Nodes and edges of one partition of the graph (a connection's catalog, content, a contributor). */
    public record Fragment(List<Node> nodes, List<Edge> edges) {
        public Fragment {
            nodes = new ArrayList<>(nodes);
            edges = new ArrayList<>(edges);
        }

        public static Fragment empty() {
            return new Fragment(List.of(), List.of());
        }
    }
}
