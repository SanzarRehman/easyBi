import { Injectable, inject, signal } from '@angular/core';
import { DrillThroughTarget, VersionSelector } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { catchError, of } from 'rxjs';

const NONE: readonly DrillThroughTarget[] = [];

/**
 * The drill-through targets of the reports on a screen, fetched once per report (and dashboard, and version). A report
 * whose targets cannot be listed simply has none. Provided per screen.
 */
@Injectable()
export class DrillThroughTargetsService {
  private readonly api = inject(ReportApi);
  private readonly loaded = signal<ReadonlyMap<string, readonly DrillThroughTarget[]>>(new Map());
  private readonly requested = new Set<string>();

  /** Fetches the targets of these reports that are not known yet. */
  load(reportIds: readonly number[], dashboardId: number | null, version: VersionSelector | null): void {
    for (const id of new Set(reportIds)) {
      const key = this.key(id, dashboardId, version);
      if (this.requested.has(key)) continue;
      this.requested.add(key);
      this.api
        .drillThroughTargets(id, dashboardId, version)
        .pipe(catchError(() => of([] as DrillThroughTarget[])))
        .subscribe((list) => this.loaded.update((m) => new Map(m).set(key, list)));
    }
  }

  /** The known targets of a report (empty until loaded). */
  of(reportId: number | null, dashboardId: number | null, version: VersionSelector | null): readonly DrillThroughTarget[] {
    if (reportId === null) return NONE;
    return this.loaded().get(this.key(reportId, dashboardId, version)) ?? NONE;
  }

  private key(reportId: number, dashboardId: number | null, version: VersionSelector | null): string {
    return `${reportId}:${dashboardId ?? ''}:${version ?? ''}`;
  }
}
