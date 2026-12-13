package com.easybi.ingest;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.connection.ConnectionSecrets;
import com.easybi.connection.ConnectionService;
import com.easybi.connection.DataConnection;
import com.easybi.connector.ConnectorFields;
import com.easybi.connector.ConnectorRegistry;
import com.easybi.connector.ConnectorType;
import com.easybi.connector.FieldDescriptor;
import com.easybi.connector.ImportConnector;
import com.easybi.connector.ImportConnector.SourceKind;
import com.easybi.identity.AppUser;
import com.easybi.ingest.ImportApi.ApiImportRequest;
import com.easybi.ingest.ImportApi.ApiPreviewRequest;
import com.easybi.ingest.ImportApi.FileImportRequest;
import com.easybi.ingest.ImportApi.Preview;
import com.easybi.ingest.ImportApi.PreviewRequest;
import com.easybi.ingest.ImportApi.RunView;
import com.easybi.ingest.ImportApi.UploadView;
import com.easybi.ingest.ImportRepository.ImportTable;
import com.easybi.ingest.ImportRepository.Trigger;
import com.easybi.ingest.UploadStore.Upload;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Imports files (CSV, Excel) and API responses into the managed data store: preview with inferred columns, then a
 * background load that replaces the table atomically. Uploaded files are deleted once imported.
 */
@Service
public class ImportService {

    static final String SCHEDULER = "system:scheduler";

    private final ConnectionService connections;
    private final ConnectorRegistry types;
    private final ConnectionSecrets secrets;
    private final UploadStore uploads;
    private final StoreLoader loader;
    private final RemoteReaders remote;
    private final ImportRepository repository;
    private final ImportRunner runner;
    private final ImportSchedules schedules;
    private final AuditService audit;
    private final IngestProperties.Import limits;
    private final CopyService copies;

    public ImportService(ConnectionService connections, ConnectorRegistry types, ConnectionSecrets secrets,
                         UploadStore uploads, StoreLoader loader, RemoteReaders remote, ImportRepository repository,
                         ImportRunner runner, ImportSchedules schedules, AuditService audit,
                         IngestProperties properties, CopyService copies) {
        this.copies = copies;
        this.connections = connections;
        this.types = types;
        this.secrets = secrets;
        this.uploads = uploads;
        this.loader = loader;
        this.remote = remote;
        this.repository = repository;
        this.runner = runner;
        this.schedules = schedules;
        this.audit = audit;
        this.limits = properties.imports();
    }

    // ---- files -----------------------------------------------------------------------------------------------------

    public UploadView upload(AppUser user, long connectionId, MultipartFile file) {
        DataConnection c = importConnection(connectionId, SourceKind.CSV, SourceKind.EXCEL);
        SourceKind kind = kind(c);
        Upload upload = uploads.save(c.id(), user.id(), file, kind == SourceKind.EXCEL);
        List<String> sheets = null;
        Preview preview = null;
        String error = null;
        try {
            if (kind == SourceKind.EXCEL) {
                sheets = ExcelSource.sheets(upload.path());
            }
            preview = preview(c, upload, fileOptions(c, Map.of()));
        } catch (ApiException e) {
            if (sheets == null && kind == SourceKind.EXCEL) {
                uploads.remove(upload.id());
                throw e;
            }
            error = e.getMessage();
        } catch (IOException e) {
            uploads.remove(upload.id());
            throw ConnectorFields.bad("The file could not be read");
        }
        audit.record(user.username(), "IMPORT_FILE_UPLOADED", "CONNECTION", c.id(), Map.of("fileName",
                upload.fileName(), "sizeBytes", upload.sizeBytes()));
        return new UploadView(upload.id(), upload.fileName(), upload.sizeBytes(), sheets, preview, error);
    }

    public Preview preview(AppUser user, long connectionId, String uploadId, PreviewRequest request) {
        DataConnection c = importConnection(connectionId, SourceKind.CSV, SourceKind.EXCEL);
        Upload upload = uploads.require(uploadId, c.id(), user.id());
        try {
            return preview(c, upload, fileOptions(c, request == null ? null : request.options()));
        } catch (IOException e) {
            throw ConnectorFields.bad("The file could not be read");
        }
    }

    public RunView importFile(AppUser user, long connectionId, String uploadId, FileImportRequest request) {
        if (request == null) {
            throw ConnectorFields.bad("The request is empty");
        }
        DataConnection c = importConnection(connectionId, SourceKind.CSV, SourceKind.EXCEL);
        String table = Names.table(request.tableName());
        Upload upload = uploads.require(uploadId, c.id(), user.id());
        Map<String, Object> options = fileOptions(c, request.options());
        List<ColumnSpec> columns;
        try {
            columns = Inference.resolve(sample(c, upload, options).columns(), request.columns());
        } catch (IOException e) {
            throw ConnectorFields.bad("The file could not be read");
        }
        ImportTable existing = repository.table(c.id(), table).orElse(null);
        Long owner = existing != null && existing.ownerId() != null ? existing.ownerId() : user.id();
        audit.record(user.username(), "IMPORT_STARTED", "CONNECTION", c.id(), Map.of("table", table,
                "fileName", upload.fileName(), "columns", columns.size()));
        Values.Parsing parsing = parsing(options);
        boolean nullInvalid = "NULL".equals(ConnectorFields.string(options, "invalidValues"));
        return runner.start(new ImportRunner.Job(c, table, Trigger.UPLOAD, user.username(), owner, List.of(),
                () -> uploads.remove(upload.id())), () -> {
                    long rows = loader.load(c.key(), table, columns, "Imported from " + upload.fileName(),
                            sink -> copyRows(source(c, upload, options), columns, parsing, nullInvalid, sink));
                    repository.saveLoaded(c.id(), table, kind(c).name(), upload.fileName(), options, columns, rows,
                            owner);
                    return rows;
                });
    }

    private Preview preview(DataConnection c, Upload upload, Map<String, Object> options) throws IOException {
        RowSource source = source(c, upload, options);
        Inference.Sample sample = Inference.sample(source, parsing(options), limits.sampleRows(),
                limits.previewRows());
        Map<String, Object> detected = new LinkedHashMap<>();
        if (source instanceof CsvSource csv) {
            detected.put("delimiter", csv.delimiter() == null ? null : String.valueOf(csv.delimiter()));
            detected.put("encoding", csv.charset() == null ? null : csv.charset().name());
        }
        return new Preview(sample.columns(), sample.rows(), detected);
    }

    private Inference.Sample sample(DataConnection c, Upload upload, Map<String, Object> options) throws IOException {
        return Inference.sample(source(c, upload, options), parsing(options), limits.sampleRows(), 0);
    }

    private RowSource source(DataConnection c, Upload upload, Map<String, Object> options) {
        return kind(c) == SourceKind.EXCEL ? new ExcelSource(upload.path(), options, limits.maxColumns())
                : new CsvSource(upload.path(), options, limits.maxColumns());
    }

    /** Streams converted rows to the sink; bad values fail the load (or become empty with {@code nullInvalid}). */
    static void copyRows(RowSource source, List<ColumnSpec> columns, Values.Parsing parsing, boolean nullInvalid,
                         StoreLoader.RowSink sink) throws IOException {
        try {
            source.read(new RowSource.RowHandler() {
                private int[] positions;
                private long row;

                @Override
                public void header(List<String> sourceNames) {
                    positions = Inference.positions(sourceNames, columns);
                    for (int i = 0; i < positions.length; i++) {
                        if (positions[i] < 0) {
                            throw ConnectorFields.bad("The data has no column '"
                                    + ConnectorFields.shorten(columns.get(i).sourceName()) + "'");
                        }
                    }
                }

                @Override
                public boolean row(List<String> values) {
                    row++;
                    List<String> out = new ArrayList<>(columns.size());
                    for (int i = 0; i < columns.size(); i++) {
                        String raw = positions[i] < values.size() ? values.get(positions[i]) : null;
                        out.add(convert(columns.get(i), raw, parsing, nullInvalid, row));
                    }
                    write(sink, out);
                    return true;
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    static String convert(ColumnSpec column, String raw, Values.Parsing parsing, boolean nullInvalid, long row) {
        try {
            return Values.convert(column, raw, parsing);
        } catch (Values.InvalidValue e) {
            if (nullInvalid) {
                return null;
            }
            throw new Values.InvalidValue("Row " + row + ", column " + column.name() + ": " + e.getMessage());
        }
    }

    private static void write(StoreLoader.RowSink sink, List<String> values) {
        try {
            sink.row(values);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- APIs ------------------------------------------------------------------------------------------------------

    public Preview apiPreview(AppUser user, long connectionId, ApiPreviewRequest request) {
        DataConnection c = importConnection(connectionId, remote.kinds());
        ApiFetcher.Call call = call(c, request == null ? null : request.request());
        Inference.Sample sample = firstPage(reader(c), call, limits.previewRows());
        return new Preview(sample.columns(), sample.rows(), Map.of());
    }

    public RunView apiImport(AppUser user, long connectionId, ApiImportRequest request) {
        if (request == null) {
            throw ConnectorFields.bad("The request is empty");
        }
        DataConnection c = importConnection(connectionId, remote.kinds());
        RemoteReader reader = reader(c);
        String table = Names.table(request.tableName());
        ApiFetcher.Call call = call(c, request.request());
        ImportSchedules.Schedule schedule = request.schedule() == null ? null
                : schedules.validate(request.schedule());
        List<ColumnSpec> columns = Inference.resolve(firstPage(reader, call, 0).columns(), request.columns());
        ImportTable existing = repository.table(c.id(), table).orElse(null);
        Long owner = existing != null && existing.ownerId() != null ? existing.ownerId() : user.id();
        String sourceName = reader.sourceName(call);
        audit.record(user.username(), "IMPORT_STARTED", "CONNECTION", c.id(), Map.of("table", table,
                "source", sourceName, "columns", columns.size()));
        return runner.start(new ImportRunner.Job(c, table, Trigger.UPLOAD, user.username(), owner,
                call.secrets().values(), null), () -> {
                    long rows = loadApi(c, table, call, columns);
                    repository.saveLoaded(c.id(), table, reader.kind().name(), sourceName, call.request(),
                            columns, rows, owner);
                    if (schedule != null) {
                        repository.table(c.id(), table).ifPresent(t -> schedules.apply(t, schedule));
                    }
                    return rows;
                });
    }

    /**
     * Reloads an API table with its stored request and columns, or a database copy from its source (files must be
     * uploaded again).
     */
    public RunView refresh(AppUser user, long connectionId, String tableName) {
        DataConnection c = importConnection(connectionId, SourceKind.values());
        ImportTable table = requireTable(c, tableName);
        if (kind(c) == SourceKind.DATABASE) {
            audit.record(user.username(), "IMPORT_STARTED", "CONNECTION", c.id(), Map.of("table",
                    table.tableName(), "trigger", Trigger.MANUAL.name()));
            return copies.refresh(c, table, Trigger.MANUAL, user.username(), false);
        }
        if (remote.forKind(kind(c)).isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "Files are not refreshed; upload the file again to "
                    + "replace the table");
        }
        audit.record(user.username(), "IMPORT_STARTED", "CONNECTION", c.id(), Map.of("table", table.tableName(),
                "trigger", Trigger.MANUAL.name()));
        return runApiRefresh(c, table, Trigger.MANUAL, user.username(), false);
    }

    /** A scheduled refresh, run in the calling thread. */
    public void refreshScheduled(ImportTable table) {
        try {
            DataConnection c = connections.require(table.connectionId());
            if (!c.usable()) {
                return;
            }
            if (copies.isCopy(c)) {
                copies.refresh(c, table, Trigger.SCHEDULED, SCHEDULER, true);
            } else if (remote.forType(c.type()).isPresent()) {
                runApiRefresh(c, table, Trigger.SCHEDULED, SCHEDULER, true);
            }
        } catch (ApiException e) {
            // Gone, or already loading: this turn is skipped.
        }
    }

    private RunView runApiRefresh(DataConnection c, ImportTable table, Trigger trigger, String actor,
                                  boolean inline) {
        Map<String, String> secretValues = secrets.open(c);
        ApiFetcher.Call call = new ApiFetcher.Call(c.config(), secretValues, table.options());
        ImportRunner.Job job = new ImportRunner.Job(c, table.tableName(), trigger, actor, table.ownerId(),
                secretValues.values(), null);
        ImportRunner.Load load = () -> {
            long rows = loadApi(c, table.tableName(), call, table.columns());
            repository.refreshed(table.id(), rows);
            return rows;
        };
        return inline ? runner.runNow(job, load) : runner.start(job, load);
    }

    private long loadApi(DataConnection c, String table, ApiFetcher.Call call, List<ColumnSpec> columns) {
        long[] row = {0};
        RemoteReader reader = reader(c);
        String from = reader.kind() == SourceKind.REST_API ? "API " : "";
        return loader.load(c.key(), table, columns, "Imported from " + from + reader.sourceName(call),
                sink -> reader.fetch(call, Integer.MAX_VALUE, records -> {
                    for (Map<String, String> record : records) {
                        row[0]++;
                        List<String> out = new ArrayList<>(columns.size());
                        for (ColumnSpec column : columns) {
                            out.add(convert(column, record.get(column.sourceName()), Values.Parsing.DEFAULT, false,
                                    row[0]));
                        }
                        try {
                            sink.row(out);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }
                    return true;
                }));
    }

    private Inference.Sample firstPage(RemoteReader reader, ApiFetcher.Call call, int previewRows) {
        List<Map<String, String>> records = new ArrayList<>();
        reader.fetch(call, 1, page -> {
            records.addAll(page.subList(0, Math.min(page.size(), limits.sampleRows())));
            return false;
        });
        if (records.isEmpty()) {
            throw ConnectorFields.bad(reader.kind() == SourceKind.REST_API
                    ? "The API returned no records at the records path; check the path and the records path"
                    : "The source returned no rows; check the table and that it has data");
        }
        Inference.Sample sample = Inference.sample(records, Values.Parsing.DEFAULT, previewRows);
        if (sample.columns().size() > limits.maxColumns()) {
            throw ConnectorFields.bad("The records have more than " + limits.maxColumns() + " fields");
        }
        return sample;
    }

    private ApiFetcher.Call call(DataConnection c, Map<String, Object> request) {
        ConnectorType type = types.require(c.type());
        return new ApiFetcher.Call(c.config(), secrets.open(c), ConnectorFields.normalize(type.tableFields(),
                request));
    }

    private RemoteReader reader(DataConnection c) {
        return remote.forKind(kind(c)).orElseThrow(() -> ConnectorFields.bad("This connection does not support "
                + "this; it is a " + c.type() + " connection"));
    }

    // ---- shared ----------------------------------------------------------------------------------------------------

    /** The connection, which must be an import connection of one of the kinds and not disabled. */
    DataConnection importConnection(long connectionId, SourceKind... kinds) {
        DataConnection c = anyImportConnection(connectionId, kinds);
        if (!c.usable()) {
            throw new ApiException(HttpStatus.CONFLICT, "The connection is disabled");
        }
        return c;
    }

    /** As {@link #importConnection} but also when disabled (reading tables and history). */
    DataConnection anyImportConnection(long connectionId, SourceKind... kinds) {
        DataConnection c = connections.require(connectionId);
        SourceKind kind = types.find(c.type()).orElse(null) instanceof ImportConnector ic ? ic.sourceKind() : null;
        if (kind == null || !List.of(kinds).contains(kind)) {
            throw ConnectorFields.bad("This connection does not support this; it is a " + c.type()
                    + " connection");
        }
        return c;
    }

    ImportTable requireTable(DataConnection c, String tableName) {
        return repository.table(c.id(), tableName == null ? "" : tableName).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "The connection has no imported table '"
                        + ConnectorFields.shorten(String.valueOf(tableName)) + "'"));
    }

    private SourceKind kind(DataConnection c) {
        return ((ImportConnector) types.require(c.type())).sourceKind();
    }

    private Map<String, Object> fileOptions(DataConnection c, Map<String, Object> input) {
        List<FieldDescriptor> fields = types.require(c.type()).tableFields().stream()
                .filter(f -> !FieldDescriptor.FILE.equals(f.kind())).toList();
        return ConnectorFields.normalize(fields, input);
    }

    static Values.Parsing parsing(Map<String, Object> options) {
        String separator = ConnectorFields.string(options, "decimalSeparator");
        return new Values.Parsing(separator == null || separator.isEmpty() ? '.' : separator.charAt(0),
                ConnectorFields.stringList(options, "dateFormats"));
    }
}
