package com.easybi.connector;

import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Copies of chosen tables of a live database (import mode), kept in the managed data store. A connection of this
 * type is the companion of one live connection and is created by EasyBI the first time a table of that connection
 * is copied ({@code POST /api/connections/{id}/copy/tables}); it is not offered under Get data.
 */
@Component
public class DatabaseCopyConnector implements ImportConnector {

    public static final String ID = "DATABASE_COPY";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Database copy";
    }

    @Override
    public String description() {
        return "Tables copied from a live database into EasyBI, refreshed manually or on a schedule.";
    }

    @Override
    public ConnectorCategory category() {
        return ConnectorCategory.DATABASE;
    }

    @Override
    public Set<ConnectorCapability> capabilities() {
        return Set.of(ConnectorCapability.IMPORT, ConnectorCapability.REFRESH_SCHEDULE);
    }

    @Override
    public SourceKind sourceKind() {
        return SourceKind.DATABASE;
    }

    @Override
    public List<FieldDescriptor> fields() {
        return List.of();
    }

    @Override
    public boolean creatable() {
        return false;
    }
}
