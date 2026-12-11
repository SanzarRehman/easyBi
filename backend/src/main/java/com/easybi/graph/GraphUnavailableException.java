package com.easybi.graph;

/** Neo4j is not configured or cannot be reached: graph-only endpoints answer 503 with this message. */
public class GraphUnavailableException extends RuntimeException {

    public GraphUnavailableException(String message) {
        super(message);
    }
}
