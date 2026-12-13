package com.easybi.share;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Bearer tokens for share links and embeds: a prefix plus 32 random bytes (base64url). Only the SHA-256 hash is
 * stored; the token itself is shown once and never logged.
 */
public final class SecretTokens {

    public static final String LINK_PREFIX = "ebl_";
    public static final String EMBED_PREFIX = "ebe_";
    private static final Pattern BODY = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private SecretTokens() {
    }

    public static String generate(String prefix) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Whether {@code token} has the shape of a token with {@code prefix} (checked before any lookup). */
    public static boolean wellFormed(String token, String prefix) {
        return token != null && token.length() == prefix.length() + 43 && token.startsWith(prefix)
                && BODY.matcher(token.substring(prefix.length())).matches();
    }

    /** Lower-case hex SHA-256 of the token. */
    public static String hash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
