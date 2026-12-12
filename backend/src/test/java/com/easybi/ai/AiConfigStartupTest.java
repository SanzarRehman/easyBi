package com.easybi.ai;

import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.embedding.EmbeddingProperties;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.settings.AiChannelOverride;
import com.easybi.ai.settings.AiChannelOverride.EnabledMode;
import com.easybi.ai.settings.AiSettingsStore;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** At startup the settings saved in the app override the environment; invalid or unreadable ones are ignored. */
class AiConfigStartupTest {

    private static final AiProperties ENV = new AiProperties(true, AiProviderType.OPENAI, null, "env-key",
            "env-model", null, null, null, null, null, null, 30, null, null, null, null);
    private static final EmbeddingProperties EMBEDDINGS = new EmbeddingProperties(null, null, null, null, null, null,
            null, null);

    @SuppressWarnings("unchecked")
    private static AiChannelRegistry start(AiSettingsStore store) {
        ObjectProvider<AiSettingsStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        return new AiConfig().aiChannelRegistry(ENV, null, JsonMapper.builder().build(), EMBEDDINGS, provider);
    }

    private static AiSettingsStore storeWith(AiChannelOverride interactive) {
        AiSettingsStore store = mock(AiSettingsStore.class);
        when(store.load()).thenReturn(Map.of(Kind.INTERACTIVE,
                new AiSettingsStore.Saved(interactive, "root", Instant.now())));
        return store;
    }

    private static AiChannelOverride model(EnabledMode enabled, String model, String url) {
        return new AiChannelOverride(enabled, url == null ? null : AiProviderType.OPENAI_COMPATIBLE, url, null, null,
                model, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void savedSettingsApplyAtStartup() {
        assertThat(start(storeWith(model(null, "ui-model", null))).current().interactive().settings().model())
                .isEqualTo("ui-model");
    }

    @Test
    void invalidOrUnreadableSavedSettingsFallBackToTheEnvironment() {
        // OPENAI_COMPATIBLE without a base URL anywhere is not valid.
        AiChannelOverride broken = new AiChannelOverride(EnabledMode.ON, AiProviderType.OPENAI_COMPATIBLE, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null);
        assertThat(start(storeWith(broken)).current().interactive().settings().model()).isEqualTo("env-model");

        AiSettingsStore failing = mock(AiSettingsStore.class);
        when(failing.load()).thenThrow(new IllegalStateException("table missing"));
        assertThat(start(failing).current().interactive().settings().model()).isEqualTo("env-model");
        assertThat(start(null).current().interactive().settings().model()).isEqualTo("env-model");
    }
}
