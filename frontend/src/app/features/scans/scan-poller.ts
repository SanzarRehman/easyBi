import { Observable, switchMap, takeWhile, timer } from 'rxjs';
import { ScanJob } from '@core/api/models';

export const SCAN_POLL_MS = 1500;

/** Emits the job every `intervalMs` until it is no longer RUNNING (the final state is emitted too). */
export function pollScan(load: (id: number) => Observable<ScanJob>, id: number, intervalMs = SCAN_POLL_MS): Observable<ScanJob> {
  return timer(0, intervalMs).pipe(
    switchMap(() => load(id)),
    takeWhile((job) => job.status === 'RUNNING', true),
  );
}
