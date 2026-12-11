package com.easybi.virtualtable;

import com.easybi.identity.AppUser;
import com.easybi.virtualtable.VirtualTableApi.CreateRequest;
import com.easybi.virtualtable.VirtualTableApi.UpdateRequest;
import com.easybi.virtualtable.VirtualTableApi.ValidateRequest;
import com.easybi.virtualtable.VirtualTableApi.Validation;
import com.easybi.virtualtable.VirtualTableApi.VirtualTableView;
import java.util.List;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Custom SQL tables. Authors (platform and data administrators, BI developers) write them; data stewards and
 * auditors can read their SQL too. Everyone else uses them through the catalog like any table.
 */
@RestController
@RequestMapping("/api/virtual-tables")
@PreAuthorize(VirtualTableController.READERS)
public class VirtualTableController {

    /** Custom SQL bypasses the policies of the tables it reads, so only data and platform admins write it. */
    static final String AUTHORS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN')";
    static final String READERS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'BI_DEVELOPER', 'DATA_STEWARD', "
            + "'AUDITOR')";

    private final VirtualTableService tables;

    public VirtualTableController(VirtualTableService tables) {
        this.tables = tables;
    }

    @GetMapping
    public List<VirtualTableView> list(@RequestParam(required = false) Long connectionId) {
        return tables.list(connectionId);
    }

    @GetMapping("/{id}")
    public VirtualTableView get(@PathVariable long id) {
        return tables.get(id);
    }

    @PostMapping("/validate")
    @PreAuthorize(AUTHORS)
    public Validation validate(@RequestBody ValidateRequest body) {
        return tables.validate(body);
    }

    @PostMapping
    @PreAuthorize(AUTHORS)
    @ResponseStatus(HttpStatus.CREATED)
    public VirtualTableView create(@AuthenticationPrincipal AppUser user, @RequestBody CreateRequest body) {
        return tables.create(user, body);
    }

    @PutMapping("/{id}")
    @PreAuthorize(AUTHORS)
    public VirtualTableView update(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                   @RequestBody UpdateRequest body) {
        return tables.update(user, id, body);
    }

    @PostMapping("/{id}/refresh")
    @PreAuthorize(AUTHORS)
    public VirtualTableView refresh(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return tables.refresh(user, id);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize(AUTHORS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                       @RequestParam(defaultValue = "false") boolean force) {
        tables.delete(user, id, force);
    }
}
