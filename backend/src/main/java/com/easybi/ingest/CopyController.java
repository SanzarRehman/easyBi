package com.easybi.ingest;

import com.easybi.connection.ConnectionController;
import com.easybi.identity.AppUser;
import com.easybi.ingest.CopyApi.CopyRequest;
import com.easybi.ingest.CopyApi.CopyView;
import com.easybi.ingest.ImportApi.RunView;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Import mode of a live database connection: which of its tables are copied into the managed data store, and
 * copying one. The copies belong to a companion connection, whose tables, schedules and runs use the usual
 * imported-table endpoints. Administrators only, like connections.
 */
@RestController
@RequestMapping("/api/connections/{id}/copy")
@PreAuthorize(ConnectionController.ADMINS)
public class CopyController {

    private final CopyService copies;

    public CopyController(CopyService copies) {
        this.copies = copies;
    }

    @GetMapping
    public CopyView view(@PathVariable long id) {
        return copies.view(id);
    }

    @PostMapping("/tables")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RunView copy(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                        @RequestBody CopyRequest body) {
        return copies.copy(user, id, body);
    }
}
