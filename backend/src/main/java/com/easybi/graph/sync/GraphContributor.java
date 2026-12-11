package com.easybi.graph.sync;

import com.easybi.graph.sync.GraphModel.Fragment;

/**
 * Extension point: another module adds its own nodes and edges to the graph, for example the business glossary
 * ({@code BusinessDomain} and {@code BusinessTerm} nodes, {@code HAS_BUSINESS_TERM} and {@code BELONGS_TO_DOMAIN}
 * edges). Declare an implementation as a Spring bean; it is picked up automatically.
 *
 * <p>Each contributor owns one partition: on every sync of that partition, its nodes and edges are merged by uid and
 * whatever it no longer returns is removed. Read only from the platform database (the system of record). Edges may
 * point at catalog nodes by their uid ({@link GraphModel.Uids}); an edge whose end is not in the graph (out of
 * scope) is skipped. Ask for a sync after a change with {@link GraphSyncService#requestPartition(String, String)}.
 */
public interface GraphContributor {

    /** The partition name: lower case letters, digits and dashes, unique, not {@code catalog-*} or {@code content}. */
    String partition();

    /** Everything this contributor wants in the graph right now. */
    Fragment contribute();
}
