package com.easybi.ai.settings;

import com.easybi.ai.AiChannelRegistry;
import com.easybi.ai.AiChannels;
import com.easybi.ai.AiConfig;
import com.easybi.ai.AiProperties;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.settings.AiChannelOverride.EnabledMode;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AiChannelRegistryTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private AiChannels build(String model, Integer metadataRate) {
        AiProperties p = new AiProperties(true, AiProviderType.OPENAI, null, "k", model, null, null, null, null, null,
                null, 30, null, null, null, null);
        AiChannelOverride meta = new AiChannelOverride(EnabledMode.ON, null, "http://local:1/v1", null, null, "llama",
                null, null, null, null, null, null, metadataRate, null, null, null);
        return AiConfig.channels(p, AiSettingsMerge.metadata(null, meta), json, "v1beta", Clock.systemUTC());
    }

    @Test
    void aSwapReplacesOnlyTheChannelsThatChanged() {
        AiChannelRegistry registry = new AiChannelRegistry(build("gpt-a", 10));
        AiChannels before = registry.current();

        AiChannels after = registry.replace(build("gpt-b", 10));
        assertThat(after.interactive()).isNotSameAs(before.interactive());
        assertThat(after.interactive().settings().model()).isEqualTo("gpt-b");
        assertThat(after.metadata()).isSameAs(before.metadata());
        assertThat(registry.current()).isSameAs(after);

        AiChannels rate = registry.replace(build("gpt-b", 11));
        assertThat(rate.interactive()).isSameAs(after.interactive());
        assertThat(rate.metadata()).isNotSameAs(after.metadata());
        assertThat(rate.metadata().limiter().perMinute()).isEqualTo(11);
    }
}
