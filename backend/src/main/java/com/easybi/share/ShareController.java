package com.easybi.share;

import com.easybi.identity.AppUser;
import com.easybi.share.ShareApi.CreatedLink;
import com.easybi.share.ShareApi.ItemType;
import com.easybi.share.ShareApi.RedeemRequest;
import com.easybi.share.ShareApi.Redeemed;
import com.easybi.share.ShareApi.ShareRequest;
import com.easybi.share.ShareApi.SharedItem;
import com.easybi.share.ShareApi.SharesView;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Sharing one dashboard or report ({@code type} is {@code dashboards} or {@code reports}). */
@RestController
@RequestMapping("/api/shares")
public class ShareController {

    private final ShareService shares;

    public ShareController(ShareService shares) {
        this.shares = shares;
    }

    @GetMapping("/with-me")
    public List<SharedItem> sharedWithMe(@AuthenticationPrincipal AppUser user) {
        return shares.sharedWithMe(user);
    }

    /** Opens an organisation link (the token travels in the body, never in a URL). */
    @PostMapping("/redeem")
    public Redeemed redeem(@AuthenticationPrincipal AppUser user, @RequestBody RedeemRequest body) {
        return shares.redeem(user, body == null ? null : body.token());
    }

    @GetMapping("/{type}/{id}")
    public SharesView view(@AuthenticationPrincipal AppUser user, @PathVariable String type, @PathVariable long id) {
        return shares.view(user, ItemType.parse(type), id);
    }

    @PutMapping("/{type}/{id}/users/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void share(@AuthenticationPrincipal AppUser user, @PathVariable String type, @PathVariable long id,
                      @PathVariable long userId, @RequestBody ShareRequest body) {
        shares.share(user, ItemType.parse(type), id, userId, body == null ? null : body.level());
    }

    @DeleteMapping("/{type}/{id}/users/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unshare(@AuthenticationPrincipal AppUser user, @PathVariable String type, @PathVariable long id,
                        @PathVariable long userId) {
        shares.unshare(user, ItemType.parse(type), id, userId);
    }

    @PostMapping("/{type}/{id}/link")
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedLink createLink(@AuthenticationPrincipal AppUser user, @PathVariable String type,
                                  @PathVariable long id) {
        return shares.createLink(user, ItemType.parse(type), id);
    }

    @DeleteMapping("/{type}/{id}/link")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeLink(@AuthenticationPrincipal AppUser user, @PathVariable String type, @PathVariable long id) {
        shares.revokeLink(user, ItemType.parse(type), id);
    }
}
