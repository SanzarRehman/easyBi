package com.easybi.ingest;

import com.easybi.ingest.ImportApi.ScheduleRequest;
import com.easybi.ingest.ImportApi.ScheduleView;
import com.easybi.ingest.ImportRepository.RunStatus;
import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes of import mode (copies of live database tables). */
public final class CopyApi {

    private CopyApi() {
    }

    /**
     * Copies (or copies again, with new settings) one catalogued table of the live connection. {@code tableName}
     * defaults to the source table's name; {@code rowLimit} to {@code easybi.connectors.copy.default-row-limit};
     * {@code schedule} to manual refreshes only.
     */
    public record CopyRequest(Long sourceTableId, String tableName, Long rowLimit, ScheduleRequest schedule) {
    }

    /**
     * One copied table. {@code truncated}: the source had more rows than {@code rowLimit} at the last load.
     * {@code sizeBytes}: about how much the last load wrote. Refresh, schedule, delete and load history are under
     * {@code /api/connections/{copyConnectionId}/tables/{tableName}} and {@code /runs}.
     */
    public record CopyTableView(String tableName, long sourceTableId, String sourceSchema, String sourceTable,
                                long rowLimit, boolean truncated, Long sizeBytes, Long rowCount,
                                OffsetDateTime lastRefreshAt, RunStatus lastStatus, String lastError,
                                ScheduleView schedule, String canonicalId, Long catalogTableId) {
    }

    /** {@code usedMb}: all copies in the managed store together, against {@code maxTotalMb}. */
    public record Limits(long defaultRowLimit, long maxRowLimit, long maxTotalMb, double usedMb) {
    }

    /** Import mode of a live connection; {@code copyConnectionId} is null until the first table is copied. */
    public record CopyView(long connectionId, Long copyConnectionId, String copyConnectionKey,
                           List<CopyTableView> tables, Limits limits) {
    }
}
