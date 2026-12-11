package com.easybi.connection;

import com.easybi.common.ApiException;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Encrypts and decrypts the secret settings of a connection as one JSON object. */
@Component
public class ConnectionSecrets {

    private final SecretCipher cipher;
    private final JsonMapper json;

    public ConnectionSecrets(SecretCipher cipher, JsonMapper json) {
        this.cipher = cipher;
        this.json = json;
    }

    public record Sealed(String ciphertext, String keyId) {
        static final Sealed NONE = new Sealed(null, null);
    }

    /** Encrypts; an empty map is stored as no secrets. 409 when secrets are given but no key is configured. */
    public Sealed seal(String connectionKey, Map<String, String> secrets) {
        if (secrets.isEmpty()) {
            return Sealed.NONE;
        }
        if (!cipher.configured()) {
            throw new ApiException(HttpStatus.CONFLICT, "EasyBi cannot store passwords or tokens: the server has no "
                    + "secret key. Set EASYBI_SECRET_KEY (base64 of 32 random bytes) and restart.");
        }
        return new Sealed(cipher.encrypt(json.writeValueAsString(secrets), aad(connectionKey)), cipher.keyId());
    }

    public Map<String, String> open(DataConnection connection) {
        if (connection.secrets() == null) {
            return Map.of();
        }
        String plain = cipher.decrypt(connection.secrets(), connection.secretKeyId(), aad(connection.key()));
        return json.readValue(plain, new TypeReference<Map<String, String>>() { });
    }

    /** Names of the stored secrets, for "is set" flags. */
    public Set<String> names(DataConnection connection) {
        return connection.secrets() == null ? Set.of() : open(connection).keySet();
    }

    private static String aad(String connectionKey) {
        return "easybi-connection:" + connectionKey;
    }
}
