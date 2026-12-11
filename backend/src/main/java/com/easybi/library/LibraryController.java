package com.easybi.library;

import com.easybi.common.PageResult;
import com.easybi.identity.AppUser;
import com.easybi.library.LibraryApi.ItemType;
import com.easybi.library.LibraryApi.LibraryItem;
import com.easybi.library.LibraryApi.Tab;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The Library and favorites. Every signed-in user; each sees only what they may read. */
@RestController
public class LibraryController {

    private final LibraryService library;

    public LibraryController(LibraryService library) {
        this.library = library;
    }

    @GetMapping("/api/library")
    public PageResult<LibraryItem> list(@AuthenticationPrincipal AppUser user,
                                        @RequestParam(required = false) String tab,
                                        @RequestParam(required = false) String type,
                                        @RequestParam(required = false) String q,
                                        @RequestParam(required = false) Long workspaceId,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "20") int size) {
        return library.list(user, Tab.parse(tab), type == null || type.isBlank() ? null : ItemType.parse(type), q,
                workspaceId, page, size);
    }

    @PutMapping("/api/favorites/{type}/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void favorite(@AuthenticationPrincipal AppUser user, @PathVariable String type, @PathVariable long id) {
        library.favorite(user, ItemType.parse(type), id);
    }

    @DeleteMapping("/api/favorites/{type}/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unfavorite(@AuthenticationPrincipal AppUser user, @PathVariable String type, @PathVariable long id) {
        library.unfavorite(user, ItemType.parse(type), id);
    }
}
