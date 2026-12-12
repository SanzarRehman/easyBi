package com.easybi.ai.embedding;

import com.easybi.ai.AiChannel;
import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.AiChannels;
import com.easybi.ai.AiGateway;
import com.easybi.ai.AiRateLimiter;
import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiProvider;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.AiSettings;
import com.easybi.ai.provider.EmbeddingTask;
import com.easybi.audit.AuditService;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Ask's question must be embedded by the same channel and model as the stored documents, and vectors of another
 * model or length must never be compared with it.
 */
class EmbeddingChannelTest {

    private final VectorSupport vectors = mock(VectorSupport.class);
    private final EmbeddingStore store = mock(EmbeddingStore.class);
    private final List<String> hostedCalls = new ArrayList<>();
    private final List<String> localCalls = new ArrayList<>();
    private int length = 4;

    private AiProvider provider(List<String> calls) {
        return new AiProvider() {
            @Override
            public AiCompletion complete(AiPrompt prompt) {
                calls.add("complete");
                return new AiCompletion("{}", null, new AiCompletion.Usage(1, 1, 2), "stop", "m");
            }

            @Override
            public boolean supportsEmbeddings() {
                return true;
            }

            @Override
            public List<float[]> embed(List<String> texts, EmbeddingTask task, Integer dimensions) {
                calls.add("embed:" + task);
                return texts.stream().map(t -> new float[length]).toList();
            }
        };
    }

    private EmbeddingService service(boolean metadataOn, Integer configuredDimensions) {
        AiSettings hosted = AiSettings.resolve(true, AiProviderType.OPENAI, null, "k", "gpt-x", null, null, null,
                null, null, null, null, null, null);
        AiSettings local = AiSettings.resolve(metadataOn, AiProviderType.OPENAI_COMPATIBLE, "http://local:11434/v1",
                null, "llama", "nomic-embed", null, null, null, null, null, null, null, null);
        AiGateway ai = new AiGateway(new AiChannels(
                new AiChannel(Kind.INTERACTIVE, hosted, provider(hostedCalls), new AiRateLimiter(30,
                        Clock.systemUTC()), "easybi.ai"),
                new AiChannel(Kind.METADATA, local, provider(localCalls), new AiRateLimiter(30, Clock.systemUTC()),
                        "easybi.ai.metadata"), false), mock(AuditService.class), JsonMapper.builder().build());
        EmbeddingProperties properties = new EmbeddingProperties(configuredDimensions, null, null, null, null, null,
                null, null);
        return new EmbeddingService(ai, vectors, store, mock(EmbeddingDocuments.class),
                mock(EmbeddingJobService.class), properties, RetrievalProperties.defaults(), mock(JdbcClient.class));
    }

    @Test
    void theQuestionIsEmbeddedOnTheMetadataChannelWithTheDocumentsModel() {
        when(vectors.available()).thenReturn(true);
        when(store.dimension("nomic-embed")).thenReturn(4);
        EmbeddingService embeddings = service(true, null);
        assertThat(embeddings.model()).isEqualTo("nomic-embed");
        assertThat(embeddings.searchable()).isTrue();
        EmbeddingService.QuestionVector q = embeddings.embedQuestion("bob", "sales by region").orElseThrow();
        assertThat(q.model()).isEqualTo("nomic-embed");
        assertThat(q.dimension()).isEqualTo(4);
        assertThat(localCalls).containsExactly("embed:QUERY");
        assertThat(hostedCalls).isEmpty();
    }

    @Test
    void withTheMetadataChannelOffAskStaysKeywordOnly() {
        when(vectors.available()).thenReturn(true);
        when(store.dimension("nomic-embed")).thenReturn(4);
        EmbeddingService embeddings = service(false, null);
        assertThat(embeddings.model()).isNull();
        assertThat(embeddings.searchable()).isFalse();
        assertThat(embeddings.embedQuestion("bob", "q")).isEmpty();
        assertThat(localCalls).isEmpty();
        assertThat(hostedCalls).isEmpty();
    }

    @Test
    void storedVectorsOfAnotherLengthAreNeverCompared() {
        when(vectors.available()).thenReturn(true);
        when(store.dimension("nomic-embed")).thenReturn(4);
        // The configured length changed since the rebuild: stored vectors are ignored, nothing is embedded.
        EmbeddingService resized = service(true, 8);
        assertThat(resized.searchable()).isFalse();
        assertThat(resized.embedQuestion("bob", "q")).isEmpty();
        assertThat(localCalls).isEmpty();

        // The model now answers with another length than the stored vectors: the question vector is dropped.
        length = 6;
        EmbeddingService changed = service(true, null);
        assertThat(changed.searchable()).isTrue();
        assertThat(changed.embedQuestion("bob", "q")).isEmpty();
        assertThat(localCalls).containsExactly("embed:QUERY");
    }

    @Test
    void nothingStoredUnderTheCurrentModelMeansNoVectorSearch() {
        when(vectors.available()).thenReturn(true);
        when(store.dimension("nomic-embed")).thenReturn(null);
        assertThat(service(true, null).embedQuestion("bob", "q")).isEmpty();
        when(vectors.available()).thenReturn(false);
        assertThat(service(true, null).searchable()).isFalse();
        assertThat(localCalls).isEmpty();
    }
}
