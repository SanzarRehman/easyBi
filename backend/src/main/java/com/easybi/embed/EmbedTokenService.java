package com.easybi.embed;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.embed.EmbedApi.CreateTokenRequest;
import com.easybi.embed.EmbedApi.CreatedToken;
import com.easybi.embed.EmbedApi.EmbedConfig;
import com.easybi.embed.EmbedApi.TokenView;
import com.easybi.embed.EmbedTokenRepository.TokenRow;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.identity.UserRepository;
import com.easybi.share.ItemLookup;
import com.easybi.share.ItemLookup.ItemRef;
import com.easybi.share.SecretTokens;
import com.easybi.share.ShareApi.ItemType;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Public embed tokens ("publish to web"): created and revoked by administrators of the item's workspace (or platform
 * administrators) for one published dashboard or report. An anonymous request with the token reads that item as its
 * creator would, which is checked again on every request: the token must be active and unexpired, public embedding
 * switched on, and the creator still enabled and an administrator of the item's workspace. Any failure is the same
 * 404, so a token reveals nothing about why it stopped working.
 */
@Service
public class EmbedTokenService {

    static final int MAX_LABEL = 200;

    /** A presented token that passed every check: run the item as {@code creator}. */
    public record Grant(long tokenId, ItemRef item, AppUser creator, List<String> allowedOrigins) {
    }

    private final EmbedTokenRepository tokens;
    private final ItemLookup items;
    private final WorkspaceAccess workspaces;
    private final UserRepository users;
    private final EmbedRateLimiter limiter;
    private final EmbedProperties properties;
    private final AuditService audit;
    private final Clock clock;

    public EmbedTokenService(EmbedTokenRepository tokens, ItemLookup items, WorkspaceAccess workspaces,
                             UserRepository users, EmbedRateLimiter limiter, EmbedProperties properties,
                             AuditService audit, Clock clock) {
        this.tokens = tokens;
        this.items = items;
        this.workspaces = workspaces;
        this.users = users;
        this.limiter = limiter;
        this.properties = properties;
        this.audit = audit;
        this.clock = clock;
    }

    public EmbedConfig config() {
        return new EmbedConfig(properties.publicEnabled(), properties.allowedOrigins(),
                properties.defaultExpiryDays(), properties.maxExpiryDays());
    }

    public CreatedToken create(AppUser user, CreateTokenRequest request) {
        if (!properties.publicEnabled()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Public embedding is turned off on this server");
        }
        if (request == null || request.itemType() == null || request.itemId() == null) {
            throw bad("Choose the dashboard or report to embed");
        }
        ItemRef item = items.require(request.itemType(), request.itemId());
        workspaces.require(user, item.workspaceId(), MemberRole.ADMIN, item.type().label());
        if (!item.published()) {
            throw new ApiException(HttpStatus.CONFLICT, "Publish the " + item.type().label().toLowerCase()
                    + " first: a public embed shows its published version");
        }
        int days = request.expiresInDays() == null ? properties.defaultExpiryDays() : request.expiresInDays();
        if (days < 1 || days > properties.maxExpiryDays()) {
            throw bad("A public embed expires after 1 to " + properties.maxExpiryDays() + " days");
        }
        String label = request.label() == null || request.label().isBlank() ? null : request.label().trim();
        if (label != null && label.length() > MAX_LABEL) {
            throw bad("The label is at most " + MAX_LABEL + " characters");
        }
        List<String> origins;
        try {
            origins = Origins.normalize(request.allowedOrigins());
        } catch (IllegalArgumentException e) {
            throw bad(e.getMessage());
        }
        String token = SecretTokens.generate(SecretTokens.EMBED_PREFIX);
        OffsetDateTime expiresAt = OffsetDateTime.ofInstant(clock.instant().plus(Duration.ofDays(days)),
                ZoneOffset.UTC);
        long id = tokens.insert(item.type(), item.id(), SecretTokens.hash(token), label, origins, expiresAt,
                user.id());
        audit.record(user.username(), "EMBED_TOKEN_CREATED", item.type().name(), item.id(), Map.of("tokenId", id,
                "expiresAt", expiresAt.toString(), "allowedOrigins", origins.size()));
        return new CreatedToken(tokens.view(id, clock.instant()).orElseThrow(), token);
    }

    /** The item's tokens, for administrators of its workspace. */
    public List<TokenView> forItem(AppUser user, ItemType type, long id) {
        ItemRef item = items.require(type, id);
        workspaces.require(user, item.workspaceId(), MemberRole.ADMIN, type.label());
        return tokens.forItem(type, id, clock.instant());
    }

    /** Every token on the server, for platform administrators. */
    public List<TokenView> all(AppUser user) {
        if (!user.hasRole(Role.PLATFORM_ADMIN)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only platform administrators can list every embed token");
        }
        return tokens.all(clock.instant());
    }

    /** Revokes a token (administrators of its item's workspace, or platform administrators). */
    public void revoke(AppUser user, long tokenId) {
        TokenRow token = tokens.findById(tokenId).orElseThrow(EmbedTokenService::tokenNotFound);
        Optional<ItemRef> item = items.find(token.itemType(), token.itemId());
        boolean allowed = user.hasRole(Role.PLATFORM_ADMIN) || item.isPresent()
                && workspaces.roleIn(user, item.get().workspaceId()).orElse(null) == MemberRole.ADMIN;
        if (!allowed) {
            throw tokenNotFound();
        }
        if (tokens.revoke(tokenId, user.id())) {
            audit.record(user.username(), "EMBED_TOKEN_REVOKED", token.itemType().name(), token.itemId(),
                    Map.of("tokenId", tokenId, "useCount", token.useCount()));
        }
    }

    /**
     * Checks a presented token for the item in the request path. {@code countUse} (data requests) also applies the
     * rate limit and counts the use; the frame-policy check does neither.
     *
     * @throws ApiException 404 for any token that is not valid for this item now, 429 over the rate limit
     */
    public Grant resolve(String rawToken, ItemType type, long itemId, boolean countUse) {
        if (!properties.publicEnabled() || !SecretTokens.wellFormed(rawToken, SecretTokens.EMBED_PREFIX)) {
            throw invalid();
        }
        TokenRow token = tokens.findByHash(SecretTokens.hash(rawToken)).orElseThrow(EmbedTokenService::invalid);
        if (token.revokedAt() != null || !token.expiresAt().toInstant().isAfter(clock.instant())
                || token.itemType() != type || token.itemId() != itemId) {
            throw invalid();
        }
        ItemRef item = items.find(type, itemId).orElseThrow(EmbedTokenService::invalid);
        AppUser creator = users.findById(token.createdBy()).map(UserRepository.UserRow::user)
                .filter(AppUser::enabled).map(AppUser::withoutPassword).orElseThrow(EmbedTokenService::invalid);
        if (workspaces.roleIn(creator, item.workspaceId()).orElse(null) != MemberRole.ADMIN) {
            throw invalid();
        }
        if (countUse) {
            if (!limiter.tryAcquire(token.id())) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many requests for this embed; try again "
                        + "in a minute");
            }
            tokens.countUse(token.id());
        }
        return new Grant(token.id(), item, creator, token.allowedOrigins());
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.NOT_FOUND, "This embed link is not valid or has expired");
    }

    private static ApiException tokenNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Embed token not found");
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
