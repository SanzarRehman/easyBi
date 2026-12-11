package com.easybi.ingest;

import com.easybi.connection.ConnectionController;
import com.easybi.identity.AppUser;
import com.easybi.ingest.ImportApi.ApiImportRequest;
import com.easybi.ingest.ImportApi.ApiPreviewRequest;
import com.easybi.ingest.ImportApi.FileImportRequest;
import com.easybi.ingest.ImportApi.Preview;
import com.easybi.ingest.ImportApi.PreviewRequest;
import com.easybi.ingest.ImportApi.RunView;
import com.easybi.ingest.ImportApi.ScheduleRequest;
import com.easybi.ingest.ImportApi.ScheduleView;
import com.easybi.ingest.ImportApi.TableView;
import com.easybi.ingest.ImportApi.UploadView;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Imported tables of CSV, Excel and REST API connections; administrators only, like connections. */
@RestController
@RequestMapping("/api/connections/{id}")
@PreAuthorize(ConnectionController.ADMINS)
public class ImportController {

    private final ImportService imports;
    private final ImportTables tables;

    public ImportController(ImportService imports, ImportTables tables) {
        this.imports = imports;
        this.tables = tables;
    }

    @PostMapping(value = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public UploadView upload(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                             @RequestPart("file") MultipartFile file) {
        return imports.upload(user, id, file);
    }

    @PostMapping("/files/{uploadId}/preview")
    public Preview preview(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                           @PathVariable String uploadId, @RequestBody(required = false) PreviewRequest body) {
        return imports.preview(user, id, uploadId, body);
    }

    @PostMapping("/files/{uploadId}/import")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RunView importFile(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                              @PathVariable String uploadId, @RequestBody FileImportRequest body) {
        return imports.importFile(user, id, uploadId, body);
    }

    @PostMapping("/api-preview")
    public Preview apiPreview(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                              @RequestBody(required = false) ApiPreviewRequest body) {
        return imports.apiPreview(user, id, body);
    }

    @PostMapping("/api-import")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RunView apiImport(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                             @RequestBody ApiImportRequest body) {
        return imports.apiImport(user, id, body);
    }

    @GetMapping("/tables")
    public List<TableView> tables(@PathVariable long id) {
        return tables.tables(id);
    }

    @GetMapping("/tables/{table}")
    public TableView table(@PathVariable long id, @PathVariable String table) {
        return tables.table(id, table);
    }

    @DeleteMapping("/tables/{table}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTable(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                            @PathVariable String table, @RequestParam(defaultValue = "false") boolean force) {
        tables.delete(user, id, table, force);
    }

    @PostMapping("/tables/{table}/refresh")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RunView refresh(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                           @PathVariable String table) {
        return imports.refresh(user, id, table);
    }

    @GetMapping("/tables/{table}/schedule")
    public ScheduleView schedule(@PathVariable long id, @PathVariable String table) {
        return tables.schedule(id, table);
    }

    @PutMapping("/tables/{table}/schedule")
    public ScheduleView setSchedule(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                    @PathVariable String table, @RequestBody ScheduleRequest body) {
        return tables.setSchedule(user, id, table, body);
    }

    @GetMapping("/runs")
    public List<RunView> runs(@PathVariable long id, @RequestParam(required = false) String table,
                              @RequestParam(defaultValue = "50") int limit) {
        return tables.runs(id, table, limit);
    }

    @GetMapping("/runs/{runId}")
    public RunView run(@PathVariable long id, @PathVariable long runId) {
        return tables.run(id, runId);
    }
}
