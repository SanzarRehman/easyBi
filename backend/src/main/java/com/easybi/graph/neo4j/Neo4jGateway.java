package com.easybi.graph.neo4j;

import com.easybi.graph.GraphProperties;
import com.easybi.graph.GraphUnavailableException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Logging;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.TransactionCallback;
import org.neo4j.driver.TransactionConfig;
import org.neo4j.driver.exceptions.AuthenticationException;
import org.neo4j.driver.exceptions.Neo4jException;
import org.neo4j.driver.exceptions.ServiceUnavailableException;
import org.neo4j.driver.exceptions.SessionExpiredException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * The one door to Neo4j (official Java driver, no Spring Data). The driver connects lazily, so the application starts
 * whether or not Neo4j is up. Reachability is checked at most every {@code health-cache-seconds}; while Neo4j is down,
 * graph-only endpoints fail fast with {@link GraphUnavailableException} (503) and everything else carries on.
 */
@Component
public class Neo4jGateway implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(Neo4jGateway.class);

    /** Reachability as last checked. {@code error} is safe to show: it never contains credentials. */
    public record Health(boolean enabled, boolean available, String error, Instant checkedAt) {
    }

    private final GraphProperties properties;
    private final Driver driver;
    private final String configError;
    private volatile Health health;

    public Neo4jGateway(GraphProperties properties) {
        this.properties = properties;
        Driver created = null;
        String error = null;
        if (properties.enabled()) {
            try {
                created = GraphDatabase.driver(properties.uri(), properties.username() == null ? AuthTokens.none()
                                : AuthTokens.basic(properties.username(), properties.password()),
                        Config.builder()
                                .withConnectionTimeout(properties.sync().connectTimeoutSeconds(), TimeUnit.SECONDS)
                                .withConnectionAcquisitionTimeout(properties.sync().connectTimeoutSeconds() * 2L,
                                        TimeUnit.SECONDS)
                                .withMaxTransactionRetryTime(1, TimeUnit.SECONDS)
                                .withLogging(Logging.slf4j())
                                .build());
            } catch (RuntimeException e) {
                error = "The Neo4j settings are not valid (easybi.graph.uri): " + e.getMessage();
                log.error(error);
            }
        }
        this.driver = created;
        this.configError = error;
        this.health = new Health(properties.enabled(), false, properties.enabled() ? error : null, null);
    }

    public boolean enabled() {
        return properties.enabled();
    }

    /** Current reachability, re-checked when the cached answer is older than the health cache. */
    public Health health() {
        Health current = health;
        if (driver == null) {
            return current;
        }
        Duration maxAge = Duration.ofSeconds(properties.sync().healthCacheSeconds());
        if (current.checkedAt() != null && current.checkedAt().plus(maxAge).isAfter(Instant.now())) {
            return current;
        }
        return check();
    }

    /** Checks reachability now. */
    public synchronized Health check() {
        if (driver == null) {
            return health;
        }
        try {
            driver.verifyConnectivity();
            health = new Health(true, true, null, Instant.now());
        } catch (AuthenticationException e) {
            health = new Health(true, false, "Neo4j rejected the credentials (easybi.graph.username/password)",
                    Instant.now());
        } catch (RuntimeException e) {
            health = new Health(true, false, "Neo4j is not reachable at the configured address", Instant.now());
        }
        return health;
    }

    /** Throws 503 unless Neo4j is configured and reachable. */
    public void requireAvailable() {
        if (!enabled()) {
            throw new GraphUnavailableException("The graph database is not configured (easybi.graph.uri is blank); "
                    + "graph exploration is off. Join paths and lineage still work.");
        }
        Health current = health();
        if (!current.available()) {
            throw new GraphUnavailableException("The graph database is unavailable: "
                    + (current.error() == null ? configError : current.error()));
        }
    }

    /** Whether Neo4j can be used right now (configured and reachable). Never throws. */
    public boolean usable() {
        return enabled() && health().available();
    }

    public <T> T read(TransactionCallback<T> work) {
        requireAvailable();
        try (Session session = session()) {
            return session.executeRead(work, txConfig());
        } catch (ServiceUnavailableException | SessionExpiredException e) {
            throw lost();
        }
    }

    public <T> T write(TransactionCallback<T> work) {
        requireAvailable();
        try (Session session = session()) {
            return session.executeWrite(work, txConfig());
        } catch (ServiceUnavailableException | SessionExpiredException e) {
            throw lost();
        }
    }

    /** Runs a schema statement (constraints, indexes) in an auto-commit transaction. */
    public void schema(String cypher) {
        requireAvailable();
        try (Session session = session()) {
            session.run(cypher).consume();
        } catch (ServiceUnavailableException | SessionExpiredException e) {
            throw lost();
        } catch (Neo4jException e) {
            log.warn("Neo4j schema statement failed: {}", e.code());
        }
    }

    private GraphUnavailableException lost() {
        health = new Health(true, false, "Neo4j stopped answering", Instant.now());
        return new GraphUnavailableException("The graph database is unavailable: Neo4j stopped answering");
    }

    private Session session() {
        return driver.session(SessionConfig.forDatabase(properties.database()));
    }

    private TransactionConfig txConfig() {
        return TransactionConfig.builder()
                .withTimeout(Duration.ofSeconds(properties.sync().queryTimeoutSeconds())).build();
    }

    @Override
    public void destroy() {
        if (driver != null) {
            driver.close();
        }
    }
}
