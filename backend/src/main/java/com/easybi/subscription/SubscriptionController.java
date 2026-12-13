package com.easybi.subscription;

import com.easybi.identity.AppUser;
import com.easybi.subscription.SubscriptionApi.RunView;
import com.easybi.subscription.SubscriptionApi.SubscriptionRequest;
import com.easybi.subscription.SubscriptionApi.SubscriptionView;
import java.util.List;
import org.springframework.http.HttpStatus;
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

/** The caller's subscriptions (owned or received). Only the owner changes, sends or deletes one. */
@RestController
@RequestMapping("/api/subscriptions")
public class SubscriptionController {

    private final SubscriptionService subscriptions;

    public SubscriptionController(SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    @GetMapping
    public List<SubscriptionView> list(@AuthenticationPrincipal AppUser user) {
        return subscriptions.list(user);
    }

    @GetMapping("/{id}")
    public SubscriptionView get(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return subscriptions.get(user, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SubscriptionView create(@AuthenticationPrincipal AppUser user, @RequestBody SubscriptionRequest body) {
        return subscriptions.create(user, body);
    }

    @PutMapping("/{id}")
    public SubscriptionView update(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                   @RequestBody SubscriptionRequest body) {
        return subscriptions.update(user, id, body);
    }

    @PostMapping("/{id}/pause")
    public SubscriptionView pause(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return subscriptions.setEnabled(user, id, false);
    }

    @PostMapping("/{id}/resume")
    public SubscriptionView resume(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return subscriptions.setEnabled(user, id, true);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        subscriptions.delete(user, id);
    }

    /** Takes the caller off the recipients. */
    @DeleteMapping("/{id}/recipients/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsubscribe(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        subscriptions.unsubscribe(user, id);
    }

    @PostMapping("/{id}/send")
    public RunView send(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return subscriptions.sendNow(user, id);
    }

    @GetMapping("/{id}/runs")
    public List<RunView> runs(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                              @RequestParam(defaultValue = "50") int limit) {
        return subscriptions.runs(user, id, limit);
    }
}
