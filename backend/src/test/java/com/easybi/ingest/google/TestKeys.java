package com.easybi.ingest.google;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/** A throw-away RSA key made for each test run, wrapped as a service-account key file (no real account). */
final class TestKeys {

    static final KeyPair PAIR = generate();

    private TestKeys() {
    }

    static String serviceAccountJson() {
        String pem = "-----BEGIN PRIVATE KEY-----\\n" + Base64.getMimeEncoder(64, new byte[] {'\n'})
                .encodeToString(PAIR.getPrivate().getEncoded()).replace("\n", "\\n") + "\\n-----END PRIVATE KEY-----\\n";
        return "{\"type\":\"service_account\",\"project_id\":\"test-project\",\"private_key_id\":\"kid-1\","
                + "\"private_key\":\"" + pem + "\",\"client_email\":\"reader@test-project.iam.example\","
                + "\"token_uri\":\"https://evil.example/token\"}";
    }

    private static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
