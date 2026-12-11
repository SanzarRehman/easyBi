package com.easybi.connection;

import com.easybi.connection.ConnectionApi.ConnectionView;
import com.easybi.connection.ConnectionApi.CreateRequest;
import com.easybi.connection.ConnectionApi.ScanRequest;
import com.easybi.connection.ConnectionApi.TestRequest;
import com.easybi.connection.ConnectionApi.TypeView;
import com.easybi.connection.ConnectionApi.UpdateRequest;
import com.easybi.connector.TestResult;
import com.easybi.identity.AppUser;
import java.util.List;
import java.util.Map;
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

/** Data connections, for platform and data administrators only. Secrets go in, never out. */
@RestController
@RequestMapping("/api/connections")
@PreAuthorize(ConnectionController.ADMINS)
public class ConnectionController {

    public static final String ADMINS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN')";

    private final ConnectionService connections;

    public ConnectionController(ConnectionService connections) {
        this.connections = connections;
    }

    @GetMapping("/types")
    public List<TypeView> types() {
        return connections.types();
    }

    @GetMapping
    public List<ConnectionView> list() {
        return connections.list();
    }

    @GetMapping("/{id}")
    public ConnectionView get(@PathVariable long id) {
        return connections.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ConnectionView create(@AuthenticationPrincipal AppUser user, @RequestBody CreateRequest body) {
        return connections.create(user, body);
    }

    @PutMapping("/{id}")
    public ConnectionView update(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                 @RequestBody UpdateRequest body) {
        return connections.update(user, id, body);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                       @RequestParam(defaultValue = "false") boolean force) {
        connections.delete(user, id, force);
    }

    @PostMapping("/test")
    public TestResult testUnsaved(@AuthenticationPrincipal AppUser user, @RequestBody TestRequest body) {
        return connections.testUnsaved(user, body);
    }

    @PostMapping("/{id}/test")
    public TestResult test(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return connections.testSaved(user, id);
    }

    @PostMapping("/{id}/scan")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Long> scan(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                  @RequestBody(required = false) ScanRequest body) {
        return Map.of("id", connections.scan(user, id, body == null ? null : body.type()));
    }
}
