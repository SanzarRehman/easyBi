package com.easybi.embed;

import com.easybi.embed.EmbedApi.CreateTokenRequest;
import com.easybi.embed.EmbedApi.CreatedToken;
import com.easybi.embed.EmbedApi.EmbedConfig;
import com.easybi.embed.EmbedApi.TokenView;
import com.easybi.identity.AppUser;
import com.easybi.share.ShareApi.ItemType;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Managing public embed tokens and reading the embed settings (signed-in users). */
@RestController
@RequestMapping("/api/embed")
public class EmbedTokenController {

    private final EmbedTokenService tokens;

    public EmbedTokenController(EmbedTokenService tokens) {
        this.tokens = tokens;
    }

    @GetMapping("/config")
    public EmbedConfig config() {
        return tokens.config();
    }

    /** One item's tokens ({@code type} and {@code id}), or with neither every token (platform administrators). */
    @GetMapping("/tokens")
    public List<TokenView> list(@AuthenticationPrincipal AppUser user, @RequestParam(required = false) String type,
                                @RequestParam(required = false) Long id) {
        if (type == null && id == null) {
            return tokens.all(user);
        }
        if (type == null || id == null) {
            throw new com.easybi.common.ApiException(HttpStatus.BAD_REQUEST, "Give both type and id, or neither");
        }
        return tokens.forItem(user, ItemType.parse(type), id);
    }

    @PostMapping("/tokens")
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedToken create(@AuthenticationPrincipal AppUser user, @RequestBody CreateTokenRequest body) {
        return tokens.create(user, body);
    }

    @DeleteMapping("/tokens/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        tokens.revoke(user, id);
    }
}
