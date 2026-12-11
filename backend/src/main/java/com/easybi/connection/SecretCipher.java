package com.easybi.connection;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM encryption of connection secrets with the key from {@code EASYBI_SECRET_KEY} (base64 of 32 random
 * bytes). Each value gets a fresh 96-bit IV; the stored text is base64 of {@code iv || ciphertext+tag}. The
 * associated data binds a ciphertext to its connection, so secrets cannot be moved between rows. The key id (first
 * 16 hex digits of the key's SHA-256) is stored next to every ciphertext, so a later key rotation knows which key
 * each row needs. The key never leaves this class and is never logged.
 */
@Component
public class SecretCipher {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final String keyId;
    private final String problem;
    private final SecureRandom random = new SecureRandom();

    public SecretCipher(@Value("${easybi.secrets.key:}") String base64Key) {
        SecretKey parsed = null;
        String id = null;
        String error = null;
        if (base64Key != null && !base64Key.isBlank()) {
            try {
                byte[] bytes = Base64.getDecoder().decode(base64Key.trim());
                if (bytes.length != 32) {
                    error = "EASYBI_SECRET_KEY must be the base64 encoding of exactly 32 bytes (it has "
                            + bytes.length + ")";
                } else {
                    parsed = new SecretKeySpec(bytes, "AES");
                    id = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).substring(0, 16);
                }
            } catch (IllegalArgumentException e) {
                error = "EASYBI_SECRET_KEY is not valid base64";
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("SHA-256 is not available", e);
            }
        }
        if (error != null) {
            throw new IllegalStateException(error + ". Generate one with: openssl rand -base64 32");
        }
        this.key = parsed;
        this.keyId = id;
        this.problem = parsed == null ? "EASYBI_SECRET_KEY is not set" : null;
    }

    public boolean configured() {
        return key != null;
    }

    /** Id of the current key, or null when none is configured. */
    public String keyId() {
        return keyId;
    }

    public String encrypt(String plaintext, String associatedData) {
        requireKey();
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(encrypted, 0, out, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not encrypt a connection secret", e);
        }
    }

    public String decrypt(String stored, String storedKeyId, String associatedData) {
        requireKey();
        if (!keyId.equals(storedKeyId)) {
            throw new IllegalStateException("A connection secret was encrypted with key " + storedKeyId
                    + ", but EASYBI_SECRET_KEY is key " + keyId);
        }
        try {
            byte[] in = Base64.getDecoder().decode(stored);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, in, 0, IV_BYTES));
            cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            byte[] plain = cipher.doFinal(in, IV_BYTES, in.length - IV_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("A connection secret could not be decrypted (wrong key or damaged data)");
        }
    }

    private void requireKey() {
        if (key == null) {
            throw new IllegalStateException(problem);
        }
    }
}
