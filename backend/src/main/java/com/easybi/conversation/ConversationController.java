package com.easybi.conversation;

import com.easybi.common.PageResult;
import com.easybi.conversation.ConversationApi.ConversationDetail;
import com.easybi.conversation.ConversationApi.ConversationSummary;
import com.easybi.conversation.ConversationApi.CreateRequest;
import com.easybi.conversation.ConversationApi.MessageRequest;
import com.easybi.conversation.ConversationApi.UpdateRequest;
import com.easybi.identity.AppUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The caller's own Ask conversations. Asking needs the AI assistant (503 when off); reading does not. */
@RestController
@RequestMapping("/api/conversations")
public class ConversationController {

    private final ConversationService conversations;

    public ConversationController(ConversationService conversations) {
        this.conversations = conversations;
    }

    @GetMapping
    public PageResult<ConversationSummary> list(@AuthenticationPrincipal AppUser user,
                                                @RequestParam(required = false) String q,
                                                @RequestParam(defaultValue = "false") boolean archived,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        return conversations.list(user, q, archived, page, size);
    }

    @GetMapping("/{id}")
    public ConversationDetail get(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return conversations.get(user, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ConversationDetail create(@AuthenticationPrincipal AppUser user, @RequestBody CreateRequest body) {
        return conversations.create(user, body);
    }

    @PostMapping("/{id}/messages")
    public ConversationDetail post(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                   @RequestBody MessageRequest body) {
        return conversations.post(user, id, body);
    }

    @PatchMapping("/{id}")
    public ConversationDetail update(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                     @RequestBody UpdateRequest body) {
        return conversations.update(user, id, body);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        conversations.delete(user, id);
    }
}
