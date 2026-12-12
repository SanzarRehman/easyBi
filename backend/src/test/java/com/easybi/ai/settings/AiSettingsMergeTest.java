package com.easybi.ai.settings;

import com.easybi.ai.AiChannels;
import com.easybi.ai.AiConfig;
import com.easybi.ai.AiMetadataProperties;
import com.easybi.ai.AiProperties;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.settings.AiChannelOverride.EnabledMode;
import com.easybi.ai.settings.AiChannelOverride.KeyMode;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Precedence: saved in the app over the environment; unset fields fall back to the environment. */
class AiSettingsMergeTest {

    private static final AiProperties ENV = new AiProperties(true, AiProviderType.OPENAI, null, "env-key", "env-model",
            "env-embed", 60, 2048, null, null, null, 30, new AiProperties.Gemini("v1", null, null), null, null, null);

    private static AiChannelOverride override(EnabledMode enabled, String model, KeyMode keyMode, String key,
                                              String embedding, Integer rate) {
        return new AiChannelOverride(enabled, null, null, keyMode, key, model, embedding, null, null, null, null,
                null, rate, null, null, null);
    }

    @Test
    void noOverrideIsTheEnvironment() {
        assertThat(AiSettingsMerge.interactive(ENV, null)).isSameAs(ENV);
        assertThat(AiSettingsMerge.metadata(null, null).enabled()).isNull();
    }

    @Test
    void savedValuesWinAndTheRestComesFromTheEnvironment() {
        AiProperties merged = AiSettingsMerge.interactive(ENV,
                override(null, "ui-model", KeyMode.STORED, "ui-key", null, 5));
        assertThat(merged.enabled()).isTrue();
        assertThat(merged.provider()).isEqualTo(AiProviderType.OPENAI);
        assertThat(merged.model()).isEqualTo("ui-model");
        assertThat(merged.apiKey()).isEqualTo("ui-key");
        assertThat(merged.embeddingModel()).isEqualTo("env-embed");
        assertThat(merged.rateLimitPerMinute()).isEqualTo(5);
        assertThat(merged.timeoutSeconds()).isEqualTo(60);

        assertThat(AiSettingsMerge.interactive(ENV, override(EnabledMode.OFF, null, KeyMode.NONE, null, null, null)))
                .satisfies(p -> {
                    assertThat(p.enabled()).isFalse();
                    assertThat(p.apiKey()).isNull();
                });
    }

    @Test
    void metadataKeepsItsThreeStates() {
        AiMetadataProperties env = new AiMetadataProperties(true, null, "http://local:11434/v1", null, "llama", null,
                null, null, null, null, null, null, null);
        assertThat(AiSettingsMerge.metadata(env, override(EnabledMode.SHARED, null, null, null, null, null))
                .enabled()).isNull();
        assertThat(AiSettingsMerge.metadata(env, override(EnabledMode.OFF, null, null, null, null, null))
                .enabled()).isFalse();
        AiMetadataProperties on = AiSettingsMerge.metadata(null,
                override(EnabledMode.ON, "qwen", null, null, "nomic", null));
        assertThat(on.enabled()).isTrue();
        assertThat(on.model()).isEqualTo("qwen");
        assertThat(on.embeddingModel()).isEqualTo("nomic");
    }

    @Test
    void sharedMetadataStillTakesItsOwnEmbeddingModel() {
        AiChannels channels = AiConfig.channels(ENV, AiSettingsMerge.metadata(null,
                override(EnabledMode.SHARED, "ignored", null, null, "ui-embed", null)), JsonMapper.builder().build(),
                "v1beta", Clock.systemUTC());
        assertThat(channels.metadataShared()).isTrue();
        assertThat(channels.metadata().settings().model()).isEqualTo("env-model");
        assertThat(channels.metadata().settings().embeddingModel()).isEqualTo("ui-embed");
    }
}
