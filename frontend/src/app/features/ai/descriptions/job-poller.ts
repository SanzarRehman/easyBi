import { Observable, switchMap, takeWhile, timer } from 'rxjs';
import { DescriptionJob } from '@core/api/models';

export const JOB_POLL_MS = 2000;

/** Emits the job every `intervalMs` until it is no longer RUNNING (the final state is emitted too). */
export function pollJob<T extends { status: string } = DescriptionJob>(load: (id: number) => Observable<T>, id: number, intervalMs = JOB_POLL_MS): Observable<T> {
  return timer(0, intervalMs).pipe(
    switchMap(() => load(id)),
    takeWhile((job) => job.status === 'RUNNING', true),
  );
}

/** 0–100, for the progress bar. */
export function jobPercent(job: Pick<DescriptionJob, 'processed' | 'totalTables'>): number {
  if (!job.totalTables) return 0;
  return Math.max(0, Math.min(100, Math.round((job.processed / job.totalTables) * 100)));
}
