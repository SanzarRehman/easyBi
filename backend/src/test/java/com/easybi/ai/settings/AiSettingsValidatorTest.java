package com.easybi.ai.settings;

import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.TokenLimitParam;
import com.easybi.ai.settings.AiChannelOverride.EnabledMode;
import com.easybi.ai.settings.AiChannelOverride.KeyMode;
import com.easybi.ai.settings.AiSettingsApi.UpdateRequest;
import com.easybi.common.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiSettingsValidatorTest {

    private static UpdateRequest request(String enabled, String provider, String baseUrl, String apiKey,
                                         String keyAction) {
        return new UpdateRequest(enabled, provider, baseUrl, apiKey, keyAction, "m", null, null, null, null, null,
                null, null, null, null, null);
    }

    private static AiChannelOverride stored(String key) {
        return new AiChannelOverride(null, null, null, KeyMode.STORED, key, null, null, null, null, null, null, null,
                null, null, null, null);
    }

    @Test
    void acceptsAFullUpdateAndNormalisesIt() {
        UpdateRequest r = new UpdateRequest("on", "gemini", " https://example.com/v1 ", "sk-new-key-123", null,
                " gemini-x ", "embed-1", 30, 1000, "OMIT", "max_completion_tokens", "json_schema", 12, "v1beta",
                "2025-01", "HIGH");
        AiChannelOverride o = AiSettingsValidator.validate(Kind.INTERACTIVE, r, null);
        assertThat(o.enabled()).isEqualTo(EnabledMode.ON);
        assertThat(o.provider()).isEqualTo(AiProviderType.GEMINI);
        assertThat(o.baseUrl()).isEqualTo("https://example.com/v1");
        assertThat(o.keyMode()).isEqualTo(KeyMode.STORED);
        assertThat(o.apiKey()).isEqualTo("sk-new-key-123");
        assertThat(o.model()).isEqualTo("gemini-x");
        assertThat(o.temperature()).isEqualTo("omit");
        assertThat(o.tokenLimitParam()).isEqualTo(TokenLimitParam.MAX_COMPLETION_TOKENS);
        assertThat(o.geminiThinkingLevel()).isEqualTo("high");
        assertThat(o.toString()).doesNotContain("sk-new-key-123");
    }

    @Test
    void blankFieldsMeanTheEnvironment() {
        AiChannelOverride o = AiSettingsValidator.validate(Kind.METADATA, new UpdateRequest(" ", "", null, "", null,
                null, " ", null, null, "", null, null, null, null, null, null), null);
        assertThat(o).usingRecursiveComparison().isEqualTo(AiChannelOverride.NONE);
    }

    @Test
    void baseUrlMustBeHttpWithAHostAndNoCredentials() {
        for (String bad : new String[] {"ftp://x/v1", "file:///etc/passwd", "http://user:pw@host/v1", "https://",
                "http://host/v1?key=abc", "not a url", "javascript:alert(1)", "http://" + "a".repeat(600)}) {
            assertThatThrownBy(() -> AiSettingsValidator.validate(Kind.INTERACTIVE,
                    request(null, null, bad, null, null), null))
                    .as(bad).isInstanceOf(ApiException.class).hasMessageContaining("baseUrl");
        }
        assertThat(AiSettingsValidator.validate(Kind.METADATA,
                request(null, null, "http://host.docker.internal:11434/v1", null, null), null).baseUrl())
                .isEqualTo("http://host.docker.internal:11434/v1");
    }

    @Test
    void rangesEnumsAndLengthsAreChecked() {
        UpdateRequest r = new UpdateRequest("maybe", "claude", null, null, null, "x".repeat(201), null, 0, 300_000,
                "3", "big", "yaml", 0, "2", "bad revision!", "ultra");
        assertThatThrownBy(() -> AiSettingsValidator.validate(Kind.INTERACTIVE, r, null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("enabled must be one of")
                .hasMessageContaining("provider must be one of")
                .hasMessageContaining("model is longer than 200")
                .hasMessageContaining("timeoutSeconds must be between 1 and 600")
                .hasMessageContaining("maxOutputTokens")
                .hasMessageContaining("temperature must be between 0 and 2")
                .hasMessageContaining("tokenLimitParam")
                .hasMessageContaining("responseFormat")
                .hasMessageContaining("rateLimitPerMinute")
                .hasMessageContaining("geminiApiVersion")
                .hasMessageContaining("geminiApiRevision")
                .hasMessageContaining("geminiThinkingLevel")
                .hasMessageNotContaining("claude");
    }

    @Test
    void sharedIsOnlyForTheMetadataChannel() {
        assertThatThrownBy(() -> AiSettingsValidator.validate(Kind.INTERACTIVE,
                request("SHARED", null, null, null, null), null)).hasMessageContaining("SHARED");
        assertThat(AiSettingsValidator.validate(Kind.METADATA, request("SHARED", null, null, null, null), null)
                .enabled()).isEqualTo(EnabledMode.SHARED);
    }

    @Test
    void aBlankKeyKeepsTheSavedOneAndClearOrEnvironmentRemoveIt() {
        AiChannelOverride kept = AiSettingsValidator.validate(Kind.INTERACTIVE, request(null, null, null, " ", null),
                stored("sk-old-key"));
        assertThat(kept.keyMode()).isEqualTo(KeyMode.STORED);
        assertThat(kept.apiKey()).isEqualTo("sk-old-key");

        AiChannelOverride cleared = AiSettingsValidator.validate(Kind.INTERACTIVE,
                request(null, null, null, null, "clear"), stored("sk-old-key"));
        assertThat(cleared.keyMode()).isEqualTo(KeyMode.NONE);
        assertThat(cleared.apiKeyOver("env-key")).isNull();

        AiChannelOverride env = AiSettingsValidator.validate(Kind.INTERACTIVE,
                request(null, null, null, null, "ENVIRONMENT"), stored("sk-old-key"));
        assertThat(env.keyMode()).isNull();
        assertThat(env.apiKeyOver("env-key")).isEqualTo("env-key");
    }

    @Test
    void aKeyWithAClearActionOrSpacesIsRefusedWithoutEchoingIt() {
        assertThatThrownBy(() -> AiSettingsValidator.validate(Kind.INTERACTIVE,
                request(null, null, null, "sk-secret-value", "CLEAR"), null))
                .hasMessageNotContaining("sk-secret-value").hasMessageContaining("not both");
        assertThatThrownBy(() -> AiSettingsValidator.validate(Kind.INTERACTIVE,
                request(null, null, null, "sk secret", null), null))
                .hasMessageNotContaining("sk secret").hasMessageContaining("printable");
        assertThatThrownBy(() -> AiSettingsValidator.validate(Kind.INTERACTIVE,
                request(null, null, null, null, "DROP"), null)).hasMessageContaining("keyAction");
    }

    @Test
    void displayUrlHidesCredentialsAndQueries() {
        assertThat(AiSettingsValidator.displayUrl("http://u:p@host:8080/v1")).isEqualTo("http://***@host:8080/v1");
        assertThat(AiSettingsValidator.displayUrl("https://h/v1?key=abc")).isEqualTo("https://h/v1");
        assertThat(AiSettingsValidator.displayUrl("https://h/v1")).isEqualTo("https://h/v1");
        assertThat(AiSettingsValidator.displayUrl(null)).isNull();
        assertThat(AiSettingsValidator.displayUrl("http://bad url")).isEqualTo("(invalid URL)");
    }
}
