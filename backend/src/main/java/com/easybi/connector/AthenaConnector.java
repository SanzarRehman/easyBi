package com.easybi.connector;

import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Amazon Athena (data in S3), imported: each table is read with one SELECT that EasyBI writes and copied into the
 * managed data store, then refreshed manually or on a schedule. The Athena JDBC 3 driver is not on Maven Central, so
 * EasyBI uses the AWS SDK v2 Athena client, which cannot back the JDBC-based live query engine. Credentials are an
 * access key (secret stored encrypted) or, when the server allows it, the server's default AWS credentials chain.
 */
@Component
public class AthenaConnector implements ImportConnector {

    public static final String ID = "ATHENA";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Amazon Athena (S3)";
    }

    @Override
    public String description() {
        return "Copy Athena tables (data in S3) into EasyBI and refresh them on a schedule.";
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
        return SourceKind.ATHENA;
    }

    @Override
    public List<FieldDescriptor> fields() {
        return List.of(
                FieldDescriptor.text("region", "Region", true, null, "e.g. eu-west-1"),
                FieldDescriptor.text("workgroup", "Workgroup", true, "primary", null),
                FieldDescriptor.text("outputLocation", "Query result location", false, null,
                        "s3://bucket/prefix/ where Athena writes results. Empty: the workgroup's setting."),
                FieldDescriptor.text("catalog", "Data catalog", true, "AwsDataCatalog", null).inAdvanced(),
                FieldDescriptor.select("credentials", "Credentials", "ACCESS_KEY", FieldDescriptor.options(
                        "ACCESS_KEY", "Access key", "DEFAULT_CHAIN", "Server's AWS credentials"),
                        "The server's credentials only work when an administrator allowed them."),
                FieldDescriptor.text("accessKeyId", "Access key id", true, null,
                        "An IAM user limited to Athena queries, Glue reads and the S3 buckets involved.")
                        .when("credentials", "ACCESS_KEY"),
                FieldDescriptor.password("secretAccessKey", "Secret access key", true, null)
                        .when("credentials", "ACCESS_KEY"),
                FieldDescriptor.number("timeoutSeconds", "Timeout (seconds)", false, 300L, 10, 3600, null)
                        .inAdvanced());
    }

    @Override
    public List<FieldDescriptor> tableFields() {
        return List.of(
                FieldDescriptor.text("database", "Database", true, null, "Glue / Athena database"),
                FieldDescriptor.text("table", "Table or view", true, null, null),
                FieldDescriptor.number("maxRows", "Max rows", false, 1_000_000L, 1, 5_000_000, null));
    }
}
