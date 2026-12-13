package com.easybi.ingest.athena;

import com.easybi.connector.ConnectorFields;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.athena.AthenaClient;

/**
 * Builds the Athena client of a connection: its region, its access key or, only when the server allows it
 * ({@code easybi.connectors.athena.allow-default-credentials}), the server's default AWS credentials chain (which
 * would otherwise let any connection administrator query with the server's own AWS identity).
 */
@Component
public class AthenaClients {

    private final boolean allowDefaultCredentials;

    public AthenaClients(@Value("${easybi.connectors.athena.allow-default-credentials:false}")
                         boolean allowDefaultCredentials) {
        this.allowDefaultCredentials = allowDefaultCredentials;
    }

    public AthenaClient open(Map<String, Object> config, Map<String, String> secrets) {
        return AthenaClient.builder()
                .region(Region.of(AthenaReader.region(config)))
                .credentialsProvider(credentials(config, secrets))
                .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(10))
                        .socketTimeout(Duration.ofSeconds(60)))
                .build();
    }

    AwsCredentialsProvider credentials(Map<String, Object> config, Map<String, String> secrets) {
        if ("DEFAULT_CHAIN".equals(ConnectorFields.string(config, "credentials"))) {
            if (!allowDefaultCredentials) {
                throw ConnectorFields.bad("The server's AWS credentials are not allowed here; use an access key "
                        + "(an administrator can allow them with easybi.connectors.athena.allow-default-credentials)");
            }
            return DefaultCredentialsProvider.builder().build();
        }
        String id = ConnectorFields.string(config, "accessKeyId");
        String secret = secrets.get("secretAccessKey");
        if (id == null || secret == null) {
            throw ConnectorFields.bad("'Access key id' and 'Secret access key' are required");
        }
        return StaticCredentialsProvider.create(AwsBasicCredentials.create(id, secret));
    }
}
