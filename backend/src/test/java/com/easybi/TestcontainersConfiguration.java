package com.easybi;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One Postgres container (pgvector image, as in production) holds both the platform database and the source
 * fixture database.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final String ADMIN_USERNAME = "admin";
    public static final String ADMIN_PASSWORD = "test-admin-password";
    /** LOCAL ONLY: a fixed key for tests (base64 of 32 bytes). */
    public static final String TEST_SECRET_KEY = "dGVzdC1vbmx5LWtleS1mb3ItZWFzeWJpLXRlc3RzLTE=";

    /** Replaces the system clock, so tests can move time for schedules and the feed. */
    @Bean
    @Primary
    MutableClock testClock() {
        return new MutableClock();
    }

    @Bean
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg17")
                .asCompatibleSubstituteFor("postgres"));
    }

    @Bean
    SourceFixture sourceFixture(PostgreSQLContainer postgres) {
        if (!postgres.isRunning()) {
            postgres.start();
        }
        return new SourceFixture(postgres);
    }

    /** The managed data store for imports: a separate database in the same container. */
    @Bean
    DatastoreFixture datastoreFixture(PostgreSQLContainer postgres) {
        if (!postgres.isRunning()) {
            postgres.start();
        }
        return new DatastoreFixture(postgres);
    }

    @Bean
    DynamicPropertyRegistrar easybiProperties(PostgreSQLContainer postgres, SourceFixture source,
                                              DatastoreFixture datastore) {
        return registry -> {
            registry.add("EASYBI_DB_URL", postgres::getJdbcUrl);
            registry.add("EASYBI_DB_USERNAME", postgres::getUsername);
            registry.add("EASYBI_DB_PASSWORD", postgres::getPassword);
            registry.add("EASYBI_SOURCE_ID", () -> "test");
            registry.add("EASYBI_SOURCE_URL", source::jdbcUrl);
            registry.add("EASYBI_SOURCE_USERNAME", source::username);
            registry.add("EASYBI_SOURCE_PASSWORD", source::password);
            registry.add("EASYBI_DATASTORE_URL", datastore::jdbcUrl);
            registry.add("EASYBI_DATASTORE_USERNAME", postgres::getUsername);
            registry.add("EASYBI_DATASTORE_PASSWORD", postgres::getPassword);
            // LOCAL ONLY: test encryption key for connection secrets.
            registry.add("EASYBI_SECRET_KEY", () -> TEST_SECRET_KEY);
            // The stub HTTP servers of the API tests listen on localhost.
            registry.add("easybi.connectors.api.allowed-hosts", () -> "localhost,127.0.0.1");
            registry.add("easybi.connectors.files.temp-dir", () -> System.getProperty("java.io.tmpdir")
                    + "/easybi-test-uploads");
            registry.add("EASYBI_ADMIN_USERNAME", () -> ADMIN_USERNAME);
            registry.add("EASYBI_ADMIN_PASSWORD", () -> ADMIN_PASSWORD);
            // Background jobs are run by the tests themselves, never by the scheduler in between.
            registry.add("easybi.scheduler.enabled", () -> "false");
            registry.add("easybi.timezone", () -> "UTC");
        };
    }
}
