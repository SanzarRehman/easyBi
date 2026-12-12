package com.easybi.knowledge.docs;

import com.easybi.identity.AppUser;
import com.easybi.knowledge.docs.DocumentApi.DocumentImpact;
import com.easybi.knowledge.docs.DocumentApi.DocumentView;
import com.easybi.knowledge.docs.DocumentApi.Excerpt;
import com.easybi.knowledge.docs.DocumentApi.FactDecision;
import com.easybi.knowledge.docs.DocumentApi.FactKind;
import com.easybi.knowledge.docs.DocumentApi.FactPage;
import com.easybi.knowledge.docs.DocumentApi.FactStatus;
import com.easybi.knowledge.docs.DocumentApi.FactView;
import com.easybi.knowledge.docs.DocumentApi.Kind;
import com.easybi.knowledge.docs.DocumentService.DecideMany;
import com.easybi.knowledge.docs.DocumentService.DecideResult;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Knowledge documents (/api/knowledge/documents). Stewards upload documents and review their facts; reading a
 * document with the AI (it costs model calls) is for platform and data admins.
 */
@RestController
@RequestMapping("/api/knowledge")
@PreAuthorize(DocumentController.STEWARDS)
public class DocumentController {

    static final String STEWARDS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD')";
    static final String ADMINS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN')";

    private final DocumentService documents;
    private final DocumentReader reader;

    public DocumentController(DocumentService documents, DocumentReader reader) {
        this.documents = documents;
        this.reader = reader;
    }

    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentView upload(@AuthenticationPrincipal AppUser user, @RequestParam Long schemaId,
                               @RequestParam(required = false) String title,
                               @RequestParam(required = false) Kind kind, @RequestPart("file") MultipartFile file) {
        return documents.upload(user, schemaId, title, kind, file);
    }

    @GetMapping("/documents")
    public List<DocumentView> documents(@RequestParam(required = false) Long schemaId) {
        return documents.documents(schemaId);
    }

    @GetMapping("/documents/{id}")
    public DocumentView document(@PathVariable long id) {
        return documents.document(id);
    }

    @DeleteMapping("/documents/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        documents.delete(user, id);
    }

    @PostMapping("/documents/{id}/read")
    @PreAuthorize(ADMINS)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public DocumentView read(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return reader.start(user, id);
    }

    @GetMapping("/documents/{id}/excerpts/{chunk}")
    public Excerpt excerpt(@PathVariable long id, @PathVariable int chunk) {
        return documents.excerpt(id, chunk);
    }

    @GetMapping("/documents/{id}/facts")
    public FactPage facts(@PathVariable long id, @RequestParam(required = false) FactStatus status,
                          @RequestParam(required = false) FactKind kind, @RequestParam(defaultValue = "0") int page,
                          @RequestParam(defaultValue = "50") int size) {
        return documents.facts(id, status, kind, page, size);
    }

    @PostMapping("/documents/{id}/facts/decide")
    public DecideResult decideMany(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                   @RequestBody DecideMany body) {
        return documents.decideMany(user, id, body);
    }

    @PostMapping("/facts/{factId}/decision")
    public FactView decide(@AuthenticationPrincipal AppUser user, @PathVariable long factId,
                           @RequestBody FactDecision body) {
        return documents.decide(user, factId, body);
    }

    @GetMapping("/documents/{id}/impact")
    public DocumentImpact impact(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return documents.impact(user, id);
    }
}
