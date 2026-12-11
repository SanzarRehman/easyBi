package com.easybi.ingest;

import com.easybi.audit.AuditService;
import com.easybi.catalog.scan.ScanService;
import com.easybi.catalog.scan.ScanService.ScanAlreadyRunningException;
import com.easybi.catalog.scan.ScanService.ScanType;
import com.easybi.common.ApiException;
import com.easybi.connection.DataConnection;
import com.easybi.feed.FeedApi.FeedType;
import com.easybi.feed.FeedApi.NewItem;
import com.easybi.feed.FeedService;
import com.easybi.ingest.ImportRepository.Run;
import com.easybi.ingest.ImportRepository.RunStatus;
import com.easybi.ingest.ImportRepository.Trigger;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Run bookkeeping of imports: results, rescans, feed items and masked errors. */
class ImportRunnerTest {

    private final ImportRepository repository = mock(ImportRepository.class);
    private final ScanService scans = mock(ScanService.class);
    private final FeedService feed = mock(FeedService.class);
    private final AuditService audit = mock(AuditService.class);
    private final ImportRunner runner = new ImportRunner(repository, scans, feed, audit, Runnable::run);
    private final DataConnection connection = new DataConnection(7, "shop", "Shop API", "REST_API",
            DataConnection.Status.ACTIVE, DataConnection.Origin.API, Map.of(), null, null, "a", null, "a", null,
            null, null, null);

    @BeforeEach
    void runs() {
        runner.scanRetryMillis(1);
        when(repository.startRun(anyLong(), anyString(), any(), anyString())).thenReturn(Optional.of(11L));
        when(repository.run(11L)).thenReturn(Optional.of(new Run(11, 7, "orders", Trigger.MANUAL,
                RunStatus.RUNNING, null, null, null, "a", null, null)));
    }

    @Test
    void successRecordsRowsAndRescansAfterARunningScan() {
        when(scans.runScanNow("shop", ScanType.INCREMENTAL, "a")).thenThrow(new ScanAlreadyRunningException())
                .thenReturn(1L);
        AtomicBoolean cleaned = new AtomicBoolean();
        assertThat(runner.start(new ImportRunner.Job(connection, "orders", Trigger.MANUAL, "a", 3L, List.of(),
                () -> cleaned.set(true)), () -> 42L).id()).isEqualTo(11);
        verify(repository).finishRun(eq(11L), eq(RunStatus.SUCCEEDED), eq(42L), anyLong(), isNull());
        verify(scans, times(2)).runScanNow("shop", ScanType.INCREMENTAL, "a");
        verify(feed, never()).add(any());
        assertThat(cleaned).isTrue();
    }

    @Test
    void aRunIsOnlySucceededAfterItsCleanUpAndTheCatalogScan() {
        List<String> order = new java.util.ArrayList<>();
        when(scans.runScanNow("shop", ScanType.INCREMENTAL, "a")).thenAnswer(i -> {
            order.add("scan");
            return 1L;
        });
        org.mockito.Mockito.doAnswer(i -> {
            order.add("finished");
            return null;
        }).when(repository).finishRun(anyLong(), any(), any(), anyLong(), any());
        runner.start(new ImportRunner.Job(connection, "orders", Trigger.MANUAL, "a", 3L, List.of(),
                () -> {
                    order.add("cleanup");
                    throw new IllegalStateException("clean-up problems are only logged");
                }), () -> {
                    order.add("load");
                    return 5L;
                });
        assertThat(order).containsExactly("load", "cleanup", "scan", "finished");
        verify(repository).finishRun(eq(11L), eq(RunStatus.SUCCEEDED), eq(5L), anyLong(), isNull());
    }

    @Test
    void scheduledFailuresReachTheOwnersFeedWithoutSecrets() {
        runner.runNow(new ImportRunner.Job(connection, "orders", Trigger.SCHEDULED, "system:scheduler", 3L,
                List.of("tok-123"), null), () -> {
                    throw new ApiException(HttpStatus.BAD_GATEWAY, "rejected tok-123");
                });
        verify(repository).finishRun(eq(11L), eq(RunStatus.FAILED), isNull(), anyLong(), eq("rejected ****"));
        verify(repository).refreshFailed(7, "orders", "rejected ****");
        ArgumentCaptor<NewItem> item = ArgumentCaptor.forClass(NewItem.class);
        verify(feed).add(item.capture());
        assertThat(item.getValue().type()).isEqualTo(FeedType.DATA_REFRESH_FAILED);
        assertThat(item.getValue().userId()).isEqualTo(3L);
        assertThat(item.getValue().dedupeKey()).isEqualTo("refresh:11");
        assertThat(item.getValue().body()).doesNotContain("tok-123");
        verify(scans, never()).runScanNow(anyString(), any(), anyString());
    }

    @Test
    void uploadFailuresAreNotFeedItemsAndOverlapsAreRefused() {
        runner.runNow(new ImportRunner.Job(connection, "orders", Trigger.UPLOAD, "a", 3L, List.of(), null), () -> {
            throw new IllegalStateException("boom");
        });
        verify(repository).finishRun(eq(11L), eq(RunStatus.FAILED), isNull(), anyLong(),
                eq("The load failed (IllegalStateException)"));
        verify(feed, never()).add(any());

        when(repository.startRun(anyLong(), anyString(), any(), anyString())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> runner.start(new ImportRunner.Job(connection, "orders", Trigger.MANUAL, "a", 3L,
                List.of(), null), () -> 1L)).isInstanceOf(ApiException.class).hasMessageContaining("already");
    }

    @Test
    void aBusyExecutorFailsTheRunInsteadOfLeavingItRunning() {
        ImportRunner busy = new ImportRunner(repository, scans, feed, audit, task -> {
            throw new java.util.concurrent.RejectedExecutionException();
        });
        busy.start(new ImportRunner.Job(connection, "orders", Trigger.MANUAL, "a", null, List.of(), null), () -> 1L);
        verify(repository).finishRun(eq(11L), eq(RunStatus.FAILED), isNull(), anyLong(),
                eq("The server is busy; try again"));
    }

    @Test
    void interruptedRunsAreFailedAtStartup() {
        when(repository.failInterrupted()).thenReturn(2);
        runner.afterSingletonsInstantiated();
        verify(repository).failInterrupted();
    }
}
