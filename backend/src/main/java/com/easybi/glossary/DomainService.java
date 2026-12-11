package com.easybi.glossary;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.glossary.GlossaryApi.DomainRequest;
import com.easybi.glossary.GlossaryApi.DomainView;
import com.easybi.identity.AppUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Business domains: a tree of subject areas that terms belong to (SEM-01). */
@Service
public class DomainService {

    private final DomainRepository repository;
    private final AuditService audit;

    public DomainService(DomainRepository repository, AuditService audit) {
        this.repository = repository;
        this.audit = audit;
    }

    public List<DomainView> list() {
        return repository.list();
    }

    public DomainView get(long id) {
        return repository.find(id).orElseThrow(DomainService::notFound);
    }

    @Transactional
    public DomainView create(AppUser user, DomainRequest request) {
        Checked c = check(request, null);
        String key = GlossaryText.key(request.key(), c.name());
        long id;
        try {
            id = repository.insert(key, c.name(), c.description(), request.ownerId(), request.parentId(), user.id());
        } catch (DuplicateKeyException e) {
            throw duplicate(key);
        }
        audit.record(user.username(), "GLOSSARY_DOMAIN_CREATED", "GLOSSARY_DOMAIN", id, details(key, c.name(),
                request));
        return get(id);
    }

    @Transactional
    public DomainView update(AppUser user, long id, DomainRequest request) {
        DomainView current = get(id);
        if (request.key() != null && !request.key().isBlank() && !request.key().trim().equals(current.key())) {
            throw GlossaryText.bad("A domain key cannot change");
        }
        Checked c = check(request, id);
        try {
            repository.update(id, c.name(), c.description(), request.ownerId(), request.parentId(), user.id());
        } catch (DuplicateKeyException e) {
            throw duplicate(current.key());
        }
        audit.record(user.username(), "GLOSSARY_DOMAIN_UPDATED", "GLOSSARY_DOMAIN", id, details(current.key(),
                c.name(), request));
        return get(id);
    }

    @Transactional
    public void delete(AppUser user, long id) {
        DomainView current = get(id);
        if (current.termCount() > 0 || current.childCount() > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "This domain still has " + current.termCount()
                    + " term(s) and " + current.childCount() + " sub-domain(s); move or delete them first");
        }
        repository.delete(id);
        audit.record(user.username(), "GLOSSARY_DOMAIN_DELETED", "GLOSSARY_DOMAIN", id,
                Map.of("key", current.key(), "name", current.name()));
    }

    private record Checked(String name, String description) {
    }

    private Checked check(DomainRequest request, Long id) {
        if (request == null) {
            throw GlossaryText.bad("A domain is required");
        }
        String name = GlossaryText.required(request.name(), "name", GlossaryText.MAX_DOMAIN_NAME);
        String description = GlossaryText.optional(request.description(), "description",
                GlossaryText.MAX_DESCRIPTION);
        if (request.ownerId() != null && !repository.userExists(request.ownerId())) {
            throw GlossaryText.bad("The owner does not exist");
        }
        if (request.parentId() != null) {
            if (repository.find(request.parentId()).isEmpty()) {
                throw GlossaryText.bad("The parent domain does not exist");
            }
            if (id != null && repository.isSelfOrDescendant(id, request.parentId())) {
                throw GlossaryText.bad("A domain cannot be inside itself or one of its sub-domains");
            }
        }
        return new Checked(name, description);
    }

    private static Map<String, Object> details(String key, String name, DomainRequest request) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("key", key);
        details.put("name", name);
        if (request.parentId() != null) {
            details.put("parentId", request.parentId());
        }
        if (request.ownerId() != null) {
            details.put("ownerId", request.ownerId());
        }
        return details;
    }

    private static ApiException duplicate(String key) {
        return new ApiException(HttpStatus.CONFLICT, "A domain with this key ('" + key
                + "') or this name under the same parent already exists");
    }

    static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Domain not found");
    }
}
