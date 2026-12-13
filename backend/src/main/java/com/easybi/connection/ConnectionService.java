package com.easybi.connection;

import com.easybi.audit.AuditService;
import com.easybi.catalog.CatalogQueryService;
import com.easybi.catalog.scan.ScanService;
import com.easybi.catalog.scan.ScanService.ScanType;
import com.easybi.common.ApiException;
import com.easybi.connection.ConnectionApi.ConnectionView;
import com.easybi.connection.ConnectionApi.CreateRequest;
import com.easybi.connection.ConnectionApi.TestRequest;
import com.easybi.connection.ConnectionApi.TypeView;
import com.easybi.connection.ConnectionApi.UpdateRequest;
import com.easybi.connection.ConnectionSecrets.Sealed;
import com.easybi.connection.DataConnection.Origin;
import com.easybi.connection.DataConnection.Status;
import com.easybi.connector.ConnectorFields;
import com.easybi.connector.ConnectorRegistry;
import com.easybi.connector.ConnectorType;
import com.easybi.connector.ImportConnector;
import com.easybi.connector.LiveDatabaseConnector;
import com.easybi.connector.RestApiConnector;
import com.easybi.connector.TestResult;
import com.easybi.datastore.ManagedStore;
import com.easybi.identity.AppUser;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Managing data connections: create, edit, test, scan and delete, every change audited. Secrets are encrypted
 * before they are stored and are never returned, logged or put in audit details (only the names of secret settings
 * that changed are).
 */
@Service
public class ConnectionService {

    private static final Logger log = LoggerFactory.getLogger(ConnectionService.class);
    static final Pattern KEY = Pattern.compile("[a-z][a-z0-9_]{0,39}");
    static final int MAX_NAME = 120;

    private final ConnectionRepository repository;
    private final ConnectorRegistry types;
    private final ConnectionSecrets secrets;
    private final SourceRegistry sources;
    private final ManagedStore store;
    private final ScanService scans;
    private final CatalogQueryService catalog;
    private final AuditService audit;
    private final JdbcClient jdbc;
    private final ApiTester apiTester;
    private final RemoteTester remote;
    private final ApplicationEventPublisher events;

    public ConnectionService(ConnectionRepository repository, ConnectorRegistry types, ConnectionSecrets secrets,
                             SourceRegistry sources, ManagedStore store, ScanService scans,
                             CatalogQueryService catalog, AuditService audit, JdbcClient jdbc,
                             ApiTester apiTester, RemoteTester remote, ApplicationEventPublisher events) {
        this.repository = repository;
        this.types = types;
        this.secrets = secrets;
        this.sources = sources;
        this.store = store;
        this.scans = scans;
        this.catalog = catalog;
        this.audit = audit;
        this.jdbc = jdbc;
        this.apiTester = apiTester;
        this.remote = remote;
        this.events = events;
    }

    // ---- reading ------------------------------------------------------------------------------------------------

    public List<TypeView> types() {
        List<TypeView> views = new ArrayList<>();
        for (ConnectorType t : types.all()) {
            if (!t.creatable()) {
                continue;
            }
            String reason = t instanceof ImportConnector && !store.available()
                    ? "The managed data store is not configured (easybi.datastore.url)" : null;
            views.add(new TypeView(t.id(), t.displayName(), t.description(), t.category(), t.capabilities(),
                    reason == null, reason, t.fields(), t.tableFields()));
        }
        return views;
    }

    public List<ConnectionView> list() {
        Map<String, Long> tables = repository.tableCounts();
        return repository.list().stream().map(c -> view(c, tables)).toList();
    }

    public ConnectionView get(long id) {
        return view(require(id), repository.tableCounts());
    }

    public DataConnection require(long id) {
        return repository.find(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Connection not found"));
    }

    private ConnectionView view(DataConnection c, Map<String, Long> tables) {
        ConnectorType type = types.find(c.type()).orElse(null);
        Set<String> stored = storedSecretNames(c);
        Map<String, Boolean> set = new TreeMap<>();
        if (type != null) {
            type.secretNames().forEach(n -> set.put(n, stored.contains(n)));
        }
        return new ConnectionView(c.id(), c.key(), c.name(), c.type(), type == null ? c.type() : type.displayName(),
                type == null ? null : type.category(), type == null ? Set.of() : type.capabilities(), c.status(),
                c.origin(), c.origin() == Origin.API, c.config(), set, tables.getOrDefault(c.key(), 0L),
                repository.datasetCount(c.key()), catalog.latestScan(c.key()).orElse(null), c.lastTestedAt(),
                c.lastTestOk(), c.lastError(), c.createdBy(), c.createdAt(), c.updatedBy(), c.updatedAt());
    }

    private Set<String> storedSecretNames(DataConnection c) {
        try {
            return secrets.names(c);
        } catch (RuntimeException e) {
            log.warn("Secrets of connection '{}' cannot be read: {}", c.key(), e.getMessage());
            return Set.of();
        }
    }

    // ---- changing -----------------------------------------------------------------------------------------------

    public ConnectionView create(AppUser user, CreateRequest request) {
        if (request == null) {
            throw ConnectorFields.bad("The request is empty");
        }
        ConnectorType type = types.require(request.type());
        if (!type.creatable()) {
            throw ConnectorFields.bad(type.displayName() + " connections are created by EasyBI; copy tables from "
                    + "a live database connection instead (import mode)");
        }
        String name = name(request.name(), null);
        if (type instanceof ImportConnector && !store.available()) {
            throw new ApiException(HttpStatus.CONFLICT, "Imported data needs the managed data store; configure "
                    + "easybi.datastore.url on the server");
        }
        String key = request.key() == null || request.key().isBlank() ? deriveKey(name) : checkKey(request.key());
        Map<String, Object> config = config(type, request.config());
        Map<String, String> secretValues = ConnectorFields.secrets(type.fields(), config, request.secrets(), Set.of());
        checkBuildable(type, config, secretValues);
        Sealed sealed = secrets.seal(key, secretValues);
        long id;
        try {
            id = repository.insert(key, name, type.id(), Origin.API, config, sealed.ciphertext(), sealed.keyId(),
                    user.username());
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "A connection with this name or key already exists");
        }
        audit.record(user.username(), "CONNECTION_CREATED", "CONNECTION", id, Map.of("key", key, "name", name,
                "type", type.id(), "secrets", List.copyOf(new java.util.TreeSet<>(secretValues.keySet()))));
        return get(id);
    }

    /**
     * A connection EasyBI creates itself (the companion of a live connection in import mode): no settings, no
     * secrets, a name and key derived from {@code baseName} (made unique).
     */
    public DataConnection createInternal(AppUser user, String typeId, String baseName) {
        ConnectorType type = types.require(typeId);
        if (type instanceof ImportConnector && !store.available()) {
            throw new ApiException(HttpStatus.CONFLICT, "Imported data needs the managed data store; configure "
                    + "easybi.datastore.url on the server");
        }
        String base = baseName.length() > MAX_NAME - 4 ? baseName.substring(0, MAX_NAME - 4).strip() : baseName;
        String name = base;
        for (int i = 2; repository.nameTaken(name, null); i++) {
            name = base + " " + i;
        }
        String key = deriveKey(name);
        long id = repository.insert(key, name, type.id(), Origin.API, Map.of(), null, null, user.username());
        audit.record(user.username(), "CONNECTION_CREATED", "CONNECTION", id, Map.of("key", key, "name", name,
                "type", type.id(), "secrets", List.of()));
        return require(id);
    }

    public ConnectionView update(AppUser user, long id, UpdateRequest request) {
        if (request == null) {
            throw ConnectorFields.bad("The request is empty");
        }
        DataConnection current = require(id);
        ConnectorType type = types.require(current.type());
        boolean managedByServer = current.origin() == Origin.PROPERTIES;
        boolean changesSettings = request.config() != null || (request.secrets() != null && !request.secrets()
                .isEmpty()) || (request.clearSecrets() != null && !request.clearSecrets().isEmpty());
        if (managedByServer && changesSettings) {
            throw new ApiException(HttpStatus.CONFLICT, "This connection is configured on the server "
                    + "(easybi.source.*); only its name and status can be changed here");
        }
        if (request.status() == Status.ERROR) {
            throw ConnectorFields.bad("status must be ACTIVE or DISABLED");
        }
        String name = request.name() == null ? current.name() : name(request.name(), id);
        Map<String, Object> config = request.config() == null ? current.config() : config(type, request.config());
        String ciphertext = current.secrets();
        String keyId = current.secretKeyId();
        List<String> secretsChanged = new ArrayList<>();
        if (!managedByServer) {
            Map<String, String> merged = new HashMap<>(current.secrets() == null ? Map.of() : secrets.open(current));
            if (request.clearSecrets() != null) {
                for (String clear : request.clearSecrets()) {
                    if (merged.remove(clear) != null) {
                        secretsChanged.add(clear);
                    }
                }
            }
            Map<String, String> given = ConnectorFields.secrets(type.fields(), config, request.secrets(),
                    merged.keySet());
            given.forEach((k, v) -> {
                merged.put(k, v);
                secretsChanged.add(k);
            });
            // Secrets of settings that no longer apply (e.g. a token after switching to basic auth) are dropped.
            merged.keySet().retainAll(type.secretNames());
            checkBuildable(type, config, merged);
            if (!secretsChanged.isEmpty() || !merged.keySet().equals(storedSecretNames(current))) {
                Sealed sealed = secrets.seal(current.key(), merged);
                ciphertext = sealed.ciphertext();
                keyId = sealed.keyId();
            }
        }
        Status status = request.status() == null ? current.status() : request.status();
        try {
            repository.update(id, name, config, ciphertext, keyId, status, user.username());
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "A connection with this name already exists");
        }
        sources.evict(id);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("key", current.key());
        if (!name.equals(current.name())) {
            details.put("name", name);
        }
        if (!config.equals(current.config())) {
            details.put("settingsChanged", changedNames(current.config(), config));
        }
        if (!secretsChanged.isEmpty()) {
            details.put("secretsChanged", List.copyOf(new java.util.TreeSet<>(secretsChanged)));
        }
        if (status != current.status()) {
            details.put("status", status.name());
        }
        audit.record(user.username(), "CONNECTION_UPDATED", "CONNECTION", id, details);
        return get(id);
    }

    /**
     * Deletes a connection. Refused (409) while datasets use its tables unless {@code force}: then those datasets
     * stop working ("no longer exists in the source") until they are changed. Catalog rows are marked REMOVED, never
     * deleted (policies and history keep their references); creating a connection with the same key later restores
     * them. Imported data is dropped from the managed store.
     */
    public void delete(AppUser user, long id, boolean force) {
        DataConnection c = require(id);
        if (c.origin() == Origin.PROPERTIES) {
            throw new ApiException(HttpStatus.CONFLICT, "This connection is configured on the server "
                    + "(easybi.source.*); remove it there instead");
        }
        long datasets = repository.datasetCount(c.key());
        if (datasets > 0 && !force) {
            throw new ApiException(HttpStatus.CONFLICT, datasets + " dataset(s) use tables of this connection. "
                    + "Delete them first, or confirm with force=true (they will stop working).");
        }
        ConnectorType type = types.find(c.type()).orElse(null);
        if (type instanceof ImportConnector && store.available()) {
            store.writerJdbc().sql("drop schema if exists "
                    + com.easybi.connector.dialect.PostgresDialect.INSTANCE.quote(ManagedStore.schemaFor(c.key()))
                    + " cascade").update();
        }
        jdbc.sql("""
                        update bi_table set status = 'REMOVED', removed_at = now(), updated_at = now()
                        where status = 'ACTIVE' and schema_id in (select id from bi_schema where source_id = ?)""")
                .param(c.key()).update();
        jdbc.sql("update bi_schema set status = 'REMOVED', removed_at = now() where status = 'ACTIVE' and source_id = ?")
                .param(c.key()).update();
        repository.delete(id);
        sources.evict(id);
        events.publishEvent(new ConnectionDeleted(id, c.key()));
        audit.record(user.username(), "CONNECTION_DELETED", "CONNECTION", id, Map.of("key", c.key(),
                "type", c.type(), "datasets", datasets, "force", force));
    }

    // ---- testing and scanning -----------------------------------------------------------------------------------

    public TestResult testUnsaved(AppUser user, TestRequest request) {
        if (request == null) {
            throw ConnectorFields.bad("The request is empty");
        }
        ConnectorType type = types.require(request.type());
        Map<String, Object> config = config(type, request.config());
        Set<String> storedNames = Set.of();
        Map<String, String> stored = Map.of();
        if (request.connectionId() != null) {
            DataConnection existing = require(request.connectionId());
            if (!existing.type().equals(type.id()) || existing.origin() != Origin.API) {
                throw ConnectorFields.bad("connectionId must be an editable connection of the same type");
            }
            stored = secrets.open(existing);
            storedNames = stored.keySet();
        }
        Map<String, String> merged = new HashMap<>(stored);
        merged.putAll(ConnectorFields.secrets(type.fields(), config, request.secrets(), storedNames));
        TestResult result = switch (type) {
            case LiveDatabaseConnector live -> {
                checkBuildable(type, config, merged);
                yield sources.testJdbc(live.jdbcSpec(config, merged), live.versionQuery());
            }
            case RestApiConnector _ -> apiTester.test(config, merged);
            default -> remote.supports(type.id()) ? remote.test(type.id(), config, merged) : sources.testStore();
        };
        audit.record(user.username(), "CONNECTION_TESTED", "CONNECTION", request.connectionId(),
                Map.of("type", type.id(), "ok", result.ok(), "saved", false));
        return result;
    }

    public TestResult testSaved(AppUser user, long id) {
        DataConnection c = require(id);
        TestResult result;
        if (RestApiConnector.ID.equals(c.type())) {
            result = apiTester.test(c.config(), secrets.open(c));
        } else if (remote.supports(c.type())) {
            result = remote.test(c.type(), c.config(), secrets.open(c));
        } else {
            result = sources.test(c);
        }
        repository.recordHealth(id, result.ok(), result.ok() ? null : result.message());
        audit.record(user.username(), "CONNECTION_TESTED", "CONNECTION", id,
                Map.of("key", c.key(), "ok", result.ok(), "saved", true));
        return result;
    }

    public long scan(AppUser user, long id, String scanType) {
        DataConnection c = require(id);
        if (!c.usable()) {
            throw new ApiException(HttpStatus.CONFLICT, "The connection is disabled");
        }
        ScanType type;
        try {
            type = scanType == null ? ScanType.INCREMENTAL : ScanType.valueOf(scanType);
        } catch (IllegalArgumentException e) {
            throw ConnectorFields.bad("type must be FULL or INCREMENTAL");
        }
        return scans.startScan(c.key(), type, user.username());
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private Map<String, Object> config(ConnectorType type, Map<String, Object> input) {
        Map<String, Object> config = ConnectorFields.normalize(type.fields(), input);
        if (type instanceof RestApiConnector) {
            checkBaseUrl(ConnectorFields.string(config, "baseUrl"));
        }
        remote.validate(type.id(), config);
        return config;
    }

    static void checkBaseUrl(String baseUrl) {
        try {
            URI uri = URI.create(baseUrl);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
                throw ConnectorFields.bad("'Base URL' must be an http(s) URL without user name or fragment");
            }
        } catch (IllegalArgumentException e) {
            throw ConnectorFields.bad("'Base URL' is not a valid URL");
        }
    }

    /** Builds the JDBC settings once, so invalid host or database names are refused on save. */
    private static void checkBuildable(ConnectorType type, Map<String, Object> config, Map<String, String> secrets) {
        if (type instanceof LiveDatabaseConnector live) {
            live.jdbcSpec(config, secrets);
        }
    }

    private String name(String raw, Long exceptId) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty() || name.length() > MAX_NAME) {
            throw ConnectorFields.bad("Give the connection a name of 1 to " + MAX_NAME + " characters");
        }
        if (repository.nameTaken(name, exceptId)) {
            throw new ApiException(HttpStatus.CONFLICT, "A connection named '" + name + "' already exists");
        }
        return name;
    }

    private String checkKey(String key) {
        if (!KEY.matcher(key).matches()) {
            throw ConnectorFields.bad("The key must start with a letter and use only a-z, 0-9 and _ (max 40)");
        }
        if (repository.keyTaken(key)) {
            throw new ApiException(HttpStatus.CONFLICT, "The key '" + key + "' is already used");
        }
        return key;
    }

    /** A key from the name: lower case, words joined by _, unique (suffix _2, _3, ...). */
    String deriveKey(String name) {
        String base = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty() || !Character.isLetter(base.charAt(0))) {
            base = "c_" + base;
        }
        base = base.length() > 36 ? base.substring(0, 36).replaceAll("_+$", "") : base;
        String key = base;
        for (int i = 2; repository.keyTaken(key); i++) {
            key = base + "_" + i;
        }
        return key;
    }

    private static List<String> changedNames(Map<String, Object> before, Map<String, Object> after) {
        Set<String> names = new LinkedHashSet<>(before.keySet());
        names.addAll(after.keySet());
        names.removeIf(n -> java.util.Objects.equals(before.get(n), after.get(n)));
        return List.copyOf(names);
    }
}
