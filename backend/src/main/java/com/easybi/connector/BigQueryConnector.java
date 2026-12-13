package com.easybi.connector;

import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Google BigQuery, imported: each table is read with one SELECT that EasyBI writes (never SQL typed by a person) and
 * copied into the managed data store, then refreshed manually or on a schedule. EasyBI's query engine is JDBC-based and
 * Google publishes no JDBC driver on Maven Central, so BigQuery is not queried live. Sign-in is a service account (its
 * JSON key stored encrypted) with BigQuery Data Viewer and BigQuery Job User; every read is capped by "maximum bytes
 * billed".
 */
@Component
public class BigQueryConnector implements ImportConnector {

    public static final String ID = "BIGQUERY";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Google BigQuery";
    }

    @Override
    public String description() {
        return "Copy BigQuery tables into EasyBI and refresh them on a schedule.";
    }

    @Override
    public ConnectorCategory category() {
        return ConnectorCategory.DATABASE;
    }

    @Override
    public Set<ConnectorCapability> capabilities() {
        return Set.of(ConnectorCapability.IMPORT, ConnectorCapability.REFRESH_SCHEDULE);
    }

    @Override
    public SourceKind sourceKind() {
        return SourceKind.BIGQUERY;
    }

    @Override
    public List<FieldDescriptor> fields() {
        return List.of(
                FieldDescriptor.text("projectId", "Project", true, null, "Google Cloud project id that runs the "
                        + "queries (and is billed)"),
                FieldDescriptor.text("location", "Location", false, null, "e.g. US, EU or europe-west2. Empty: "
                        + "BigQuery finds it."),
                FieldDescriptor.password("serviceAccountKey", "Service account key (JSON)", true,
                        "Roles: BigQuery Data Viewer and BigQuery Job User."),
                FieldDescriptor.number("maxGbBilled", "Max GB billed per read", false, 10L, 1, 100_000,
                        "A read that would scan more fails instead of running.").inAdvanced(),
                FieldDescriptor.number("timeoutSeconds", "Timeout (seconds)", false, 300L, 10, 3600, null)
                        .inAdvanced());
    }

    @Override
    public List<FieldDescriptor> tableFields() {
        return List.of(
                FieldDescriptor.text("dataset", "Dataset", true, null, null),
                FieldDescriptor.text("table", "Table or view", true, null, null),
                FieldDescriptor.text("project", "Data project", false, null,
                        "Project that holds the dataset, e.g. bigquery-public-data. Empty: the connection's."),
                FieldDescriptor.number("maxRows", "Max rows", false, 1_000_000L, 1, 5_000_000, null));
    }
}
