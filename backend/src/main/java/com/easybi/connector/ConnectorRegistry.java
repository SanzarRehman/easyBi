package com.easybi.connector;

import com.easybi.common.ApiException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Every {@link ConnectorType} bean, by id, in a stable order (databases, files, online services). */
@Component
public class ConnectorRegistry {

    private final Map<String, ConnectorType> types = new LinkedHashMap<>();

    public ConnectorRegistry(List<ConnectorType> connectorTypes) {
        connectorTypes.stream()
                .sorted(java.util.Comparator.comparing(ConnectorType::category).thenComparing(ConnectorType::id))
                .forEach(t -> {
                    if (types.putIfAbsent(t.id(), t) != null) {
                        throw new IllegalStateException("Two connector types share the id " + t.id());
                    }
                });
    }

    public List<ConnectorType> all() {
        return List.copyOf(types.values());
    }

    public Optional<ConnectorType> find(String id) {
        return Optional.ofNullable(id == null ? null : types.get(id));
    }

    /** The type, or 400 naming the allowed ones. */
    public ConnectorType require(String id) {
        return find(id).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                "Unknown connection type '" + ConnectorFields.shorten(id) + "'. Allowed: "
                        + String.join(", ", types.keySet())));
    }
}
