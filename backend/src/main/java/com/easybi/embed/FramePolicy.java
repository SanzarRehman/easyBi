package com.easybi.embed;

import com.easybi.common.ApiException;
import com.easybi.share.ShareApi.ItemType;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Who may frame an embed page ({@code Content-Security-Policy: frame-ancestors}). The embed pages are the only
 * frameable part of EasyBI: a SECURE embed ({@code /embed/dashboards/12}, viewers sign in) may be framed by EasyBI
 * itself and {@code easybi.embed.allowed-origins}; a PUBLIC one ({@code ...?token=...}) by the token's origins, or by
 * any site when the token names none. Anything else, including a token that is not valid for the page, is
 * {@code 'none'}.
 */
@Component
public class FramePolicy {

    static final String NONE = "'none'";
    private static final Pattern EMBED_PATH = Pattern.compile("/embed/(dashboards|reports)/(\\d{1,18})/?");

    private final EmbedTokenService tokens;
    private final EmbedProperties properties;

    public FramePolicy(EmbedTokenService tokens, EmbedProperties properties) {
        this.tokens = tokens;
        this.properties = properties;
    }

    /** {@code frame-ancestors} for SECURE embeds. */
    public String secure() {
        return sources("'self'", properties.allowedOrigins());
    }

    /** {@code frame-ancestors} for a checked public token. */
    public static String forToken(List<String> origins) {
        return origins.isEmpty() ? "*" : sources(null, origins);
    }

    /** {@code frame-ancestors} for the page at {@code originalUri} (path and query as the browser asked for it). */
    public String forPage(String originalUri) {
        if (originalUri == null || originalUri.length() > 4096) {
            return NONE;
        }
        int q = originalUri.indexOf('?');
        String path = q < 0 ? originalUri : originalUri.substring(0, q);
        Matcher m = EMBED_PATH.matcher(path);
        if (!m.matches()) {
            return NONE;
        }
        String token = q < 0 ? null : param(originalUri.substring(q + 1), "token");
        if (token == null) {
            return secure();
        }
        try {
            return forToken(tokens.resolve(token, ItemType.parse(m.group(1)), Long.parseLong(m.group(2)), false)
                    .allowedOrigins());
        } catch (ApiException e) {
            return NONE;
        }
    }

    private static String sources(String first, List<String> origins) {
        StringBuilder sb = new StringBuilder(first == null ? "" : first);
        for (String origin : origins) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(origin);
        }
        return sb.isEmpty() ? NONE : sb.toString();
    }

    private static String param(String query, String name) {
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            if (key.equals(name)) {
                try {
                    return eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                } catch (IllegalArgumentException e) {
                    return "";
                }
            }
        }
        return null;
    }
}
