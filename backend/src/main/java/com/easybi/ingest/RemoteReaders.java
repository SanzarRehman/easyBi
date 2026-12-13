package com.easybi.ingest;

import com.easybi.connection.RemoteTester;
import com.easybi.connector.ConnectorRegistry;
import com.easybi.connector.ImportConnector;
import com.easybi.connector.ImportConnector.SourceKind;
import com.easybi.connector.TestResult;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Every {@link RemoteReader}, by the source kind it reads; also the connection tester of the non-REST ones. */
@Component
public class RemoteReaders implements RemoteTester {

    private final Map<SourceKind, RemoteReader> readers = new EnumMap<>(SourceKind.class);
    private final ConnectorRegistry types;

    public RemoteReaders(List<RemoteReader> readers, ConnectorRegistry types) {
        readers.forEach(r -> this.readers.put(r.kind(), r));
        this.types = types;
    }

    /** The reader of an import connector type, if it is read over the network. */
    public Optional<RemoteReader> forType(String type) {
        return types.find(type).filter(t -> t instanceof ImportConnector)
                .map(t -> readers.get(((ImportConnector) t).sourceKind()));
    }

    public Optional<RemoteReader> forKind(SourceKind kind) {
        return Optional.ofNullable(readers.get(kind));
    }

    /** The kinds read over the network. */
    public SourceKind[] kinds() {
        return readers.keySet().toArray(SourceKind[]::new);
    }

    @Override
    public boolean supports(String type) {
        return forType(type).filter(r -> r.kind() != SourceKind.REST_API).isPresent();
    }

    @Override
    public TestResult test(String type, Map<String, Object> config, Map<String, String> secrets) {
        return forType(type).orElseThrow().test(config, secrets);
    }

    @Override
    public void validate(String type, Map<String, Object> config) {
        forType(type).ifPresent(r -> r.validate(config));
    }
}
