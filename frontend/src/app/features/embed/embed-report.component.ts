import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, numberAttribute, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DashboardReportRef, QueryResult, ReportDrill, TileResult } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { ShareApi } from '@core/api/share-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ChartPoint } from '@shared/charts/chart-points';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { DrillState, drillDown, drillPointValue, drillRequest, drillUp, drilledVisual, expandLevel, initialDrill, reportDrill } from '@shared/query/drill';
import { DrillHierarchy, datasetHierarchies } from '@shared/query/hierarchy-drill';
import { DatasetApi } from '@core/api/dataset-api.service';
import { DashboardTileComponent } from '@features/dashboards/dashboard-tile.component';
import { TileFullscreenDialogComponent } from '@features/dashboards/dialogs/tile-fullscreen-dialog.component';
import { Observable, Subject, catchError, map, of, switchMap, tap } from 'rxjs';
import { EmbedBrowser } from './embed-browser';
import { EmbedSignInComponent } from './embed-sign-in.component';
import { REPORT_TILE_ID, appUrl, embedHierarchies, reportRef, reportTile } from './embed-view';

/** The report and the hierarchies its tile may drill. */
type EmbeddedReport = DashboardReportRef & { hierarchies: DrillHierarchy[] };

/**
 * One report inside another site (`/embed/reports/:id`), always its published version, shown as a single tile with the
 * chart, drill and states of a dashboard tile. SECURE without a token (sign in, own data), PUBLIC with `?token=`.
 */
@Component({
  selector: 'eb-embed-report',
  imports: [EmptyStateComponent, SkeletonComponent, DashboardTileComponent, EmbedSignInComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="embed">
    @if (needsSignIn()) {
      <eb-embed-sign-in noun="report" [openUrl]="openUrl()" [blocked]="signInBlocked" />
    } @else if (report.error()) {
      <eb-empty-state icon="report" title="This report is not available" [message]="notAvailable()" />
    } @else if (report.value()) {
      @let r = report.value()!;
      <div class="single">
        <eb-dashboard-tile
          [tile]="tile()"
          [report]="r"
          [result]="tileResult()"
          [loading]="running()"
          [interactive]="!!drill()"
          [embedded]="true"
          [drill]="drill()"
          (drillDown)="drillDown($event)"
          (drillUp)="drillUp()"
          (expand)="expand()"
          (refresh)="execute()"
          (fullscreen)="fullscreen(r)"
        />
      </div>
    } @else {
      <eb-skeleton [rows]="6" />
    }
  </div>`,
  styleUrl: './embed.scss',
})
export class EmbedReportComponent {
  private readonly reports = inject(ReportApi);
  private readonly shares = inject(ShareApi);
  private readonly auth = inject(AuthService);
  private readonly dialogs = inject(DialogService);
  private readonly datasets = inject(DatasetApi);

  readonly reportId = input.required<number, unknown>({ transform: numberAttribute });
  readonly token = input<string | undefined>();

  protected readonly needsSignIn = computed(() => !this.token() && !this.auth.isAuthenticated());
  protected readonly signInBlocked = inject(EmbedBrowser).consumeSignInAttempt() && !this.auth.isAuthenticated();
  protected readonly openUrl = computed(() => appUrl('reports', this.reportId()));
  protected readonly tile = computed(() => reportTile(this.reportId()));

  protected readonly report = rxResource({
    request: () => (this.needsSignIn() ? null : { id: this.reportId(), token: this.token() ?? null }),
    loader: ({ request }) => (request ? this.load(request.id, request.token) : of(null)),
  });
  protected readonly drill = signal<DrillState | null>(null);
  protected readonly result = signal<QueryResult | null>(null);
  protected readonly failure = signal<string | null>(null);
  protected readonly running = signal(false);
  protected readonly tileResult = computed<TileResult | null>(() => {
    const failure = this.failure();
    if (failure) return { tileId: REPORT_TILE_ID, reportId: this.reportId(), result: null, errorStatus: 500, error: failure };
    const result = this.result();
    return result ? { tileId: REPORT_TILE_ID, reportId: this.reportId(), result, errorStatus: null, error: null } : null;
  });

  private readonly runs = new Subject<ReportDrill | null>();

  constructor() {
    this.runs
      .pipe(
        tap(() => this.running.set(true)),
        switchMap((drill) => this.runRequest(drill).pipe(catchError(() => of(null)))),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((result) => {
        this.running.set(false);
        this.failure.set(result ? null : 'The data could not be loaded. Try again in a moment.');
        if (result) this.result.set(result);
      });
    effect(() => {
      const r = this.report.value();
      untracked(() => {
        if (!r) return;
        this.drill.set(r.visual ? initialDrill(r.visual.type, r.query, r.hierarchies) : null);
        this.execute();
      });
    });
  }

  private load(id: number, token: string | null): Observable<EmbeddedReport> {
    if (token) {
      return this.shares.publicReport(id, token).pipe(map((r) => ({ ...reportRef(r), hierarchies: embedHierarchies(r.hierarchies, r.fields).get(r.datasetId) ?? [] })));
    }
    return this.reports.get(id, 'PUBLISHED').pipe(
      switchMap((r) => {
        const ref = reportRef({ id: r.id, name: r.version.name, description: r.version.description, datasetId: r.version.datasetId, visual: r.version.visual, query: r.version.query }, r.version.versionNo);
        return this.datasets.get(r.version.datasetId).pipe(
          map((d) => datasetHierarchies(d)),
          catchError(() => of([])),
          map((hierarchies) => ({ ...ref, hierarchies })),
        );
      }),
    );
  }

  private runRequest(drill: ReportDrill | null): Observable<QueryResult> {
    const state = drillRequest(this.drill());
    const filters = state?.filters ?? [];
    const token = this.token();
    if (token) return this.shares.runPublicReport(this.reportId(), token, { filters, drill });
    return this.reports.run(this.reportId(), { filters, drill, version: 'PUBLISHED' });
  }

  execute(): void {
    this.runs.next(reportDrill(drillRequest(this.drill())));
  }

  protected notAvailable(): string {
    return this.token()
      ? 'This embed link is not valid any more: it may have expired or been revoked.'
      : 'It may not be published, or you do not have access to it.';
  }

  drillDown(point: ChartPoint): void {
    const state = this.drill();
    if (!state) return;
    const value = drillPointValue(state, point);
    const next = value === null ? null : drillDown(state, value);
    if (next) this.setDrill(next);
  }

  expand(): void {
    const state = this.drill();
    const next = state ? expandLevel(state) : null;
    if (next) this.setDrill(next);
  }

  drillUp(): void {
    const state = this.drill();
    if (state && state.levels.length > 1) this.setDrill(drillUp(state));
  }

  private setDrill(state: DrillState): void {
    this.drill.set(state);
    this.execute();
  }

  fullscreen(r: DashboardReportRef): void {
    if (!r.visual) return;
    this.dialogs.open(
      TileFullscreenDialogComponent,
      { title: r.name ?? 'Report', visual: drilledVisual(r.visual, this.drill()), result: this.result() },
      { width: '92vw', maxWidth: '1600px', autoFocus: 'dialog' },
    );
  }
}
