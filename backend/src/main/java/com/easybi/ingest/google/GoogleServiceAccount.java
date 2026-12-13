package com.easybi.ingest.google;

import com.easybi.common.ApiException;
import com.easybi.connector.ConnectorFields;
import com.easybi.ingest.RemoteReader;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Access tokens for a Google service account: a JWT signed with the account's private key (RS256) exchanged at
 * Google's token endpoint (OAuth 2.0 JWT bearer grant), without any Google SDK. The token endpoint is EasyBI's own
 * ({@link GoogleEndpoints#token()}), never the {@code token_uri} of the key file. Tokens are cached until a minute
 * before they expire. Neither the key nor a token is ever logged or put in an error message.
 */
@Component
public class GoogleServiceAccount {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration LIFETIME = Duration.ofHours(1);

    private final GoogleHttp http;
    private final Clock clock;
    private final Map<String, Token> cache = new ConcurrentHashMap<>();

    @Autowired
    public GoogleServiceAccount(GoogleHttp http) {
        this(http, Clock.systemUTC());
    }

    GoogleServiceAccount(GoogleHttp http, Clock clock) {
        this.http = http;
        this.clock = clock;
    }

    /** The parts of a service-account JSON key that are used. */
    public record Key(String clientEmail, String keyId, PrivateKey privateKey) {
        @Override
        public String toString() {
            return "Key[" + clientEmail + "]";
        }
    }

    private record Token(String value, Instant expires) {
    }

    /** Reads a JSON key file; 400 (without the key's content) when it is not a service-account key. */
    public static Key parse(String json) {
        JsonNode node;
        try {
            node = json == null ? null : JSON.readTree(json);
        } catch (JacksonException e) {
            node = null;
        }
        if (node == null || !node.isObject() || !"service_account".equals(text(node, "type"))
                || text(node, "client_email") == null || text(node, "private_key") == null) {
            throw ConnectorFields.bad("The service account key must be the JSON key file of a Google service "
                    + "account (type service_account, with client_email and private_key)");
        }
        String pem = text(node, "private_key").replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        try {
            PrivateKey key = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
            return new Key(text(node, "client_email"), text(node, "private_key_id"), key);
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            throw ConnectorFields.bad("The service account key's private_key is not a valid RSA key");
        }
    }

    /** An access token for the scope (cached). */
    public String token(String keyJson, String scope, Duration timeout) {
        Key key = parse(keyJson);
        String cacheKey = key.clientEmail() + '\u0000' + scope + '\u0000' + Integer.toHexString(keyJson.hashCode());
        Token cached = cache.get(cacheKey);
        Instant now = clock.instant();
        if (cached != null && cached.expires().isAfter(now.plusSeconds(60))) {
            return cached.value();
        }
        String form = "grant_type=" + encode("urn:ietf:params:oauth:grant-type:jwt-bearer") + "&assertion="
                + encode(assertion(key, scope, now));
        GoogleHttp.Response response = http.post(http.endpoints().token(),
                Map.of("Content-Type", "application/x-www-form-urlencoded", "Accept", "application/json"), form,
                timeout);
        JsonNode body = json(response);
        if (response.status() != 200 || text(body, "access_token") == null) {
            String reason = body == null ? null : text(body, "error_description");
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Google refused the service account (HTTP "
                    + response.status() + (reason == null ? "" : ": " + RemoteReader.cut(reason)) + ")");
        }
        long expiresIn = body.path("expires_in").asLong(3600);
        Token token = new Token(text(body, "access_token"), now.plusSeconds(expiresIn));
        cache.put(cacheKey, token);
        return token.value();
    }

    /** The signed JWT: header and claims as Google's JWT bearer flow expects them. */
    String assertion(Key key, String scope, Instant now) {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        if (key.keyId() != null) {
            header.put("kid", key.keyId());
        }
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", key.clientEmail());
        claims.put("scope", scope);
        claims.put("aud", http.endpoints().token().toString());
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.plus(LIFETIME).getEpochSecond());
        String signingInput = base64Url(JSON.writeValueAsBytes(header)) + "." + base64Url(JSON.writeValueAsBytes(
                claims));
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(key.privateKey());
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + base64Url(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("RS256 signing is not available", e);
        }
    }

    static JsonNode json(GoogleHttp.Response response) {
        try {
            return JSON.readTree(response.body());
        } catch (JacksonException e) {
            return null;
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || !value.isString() ? null : value.asString();
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
