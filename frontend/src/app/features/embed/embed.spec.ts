import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { Dashboard, DashboardRun, QueryResult, Report } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { ShareApi } from '@core/api/share-api.service';
import { EmbedDashboard, EmbedReport } from '@core/api/share-models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { DashboardTileComponent } from '@features/dashboards/dashboard-tile.component';
import { TileFullscreenDialogComponent } from '@features/dashboards/dialogs/tile-fullscreen-dialog.component';
import { RESULT, dashboard, dataset, datasetField, fakeAi, fakeDialogs } from '@features/dashboards/testing/dashboard-fixtures';
import { EmbedBrowser, SIGNED_IN_MESSAGE } from './embed-browser';
import { EmbedDashboardComponent } from './embed-dashboard.component';
import { EmbedReportComponent } from './embed-report.component';
import { EmbedSignInComponent } from './embed-sign-in.component';
import { EmbedSignedInComponent } from './embed-signed-in.component';
import { REPORT_TILE_ID, appUrl, embedFields, fromDashboard, fromPublicDashboard, reportRef, reportTile } from './embed-view';

/** Yearly result of a date tile (drillable). */
const YEARLY: QueryResult = {
  ...RESULT,
  truncated: false,
  warnings: [],
  columns: [
    { name: 'created__year', label: 'Created (Year)', role: 'DIMENSION', dataType: 'DATE', format: 'DATE', masked: false, field: 'created', aggregation: null, timeGrain: 'YEAR' },
    RESULT.columns[1],
  ],
  rows: [
    ['2025-01-01', 4],
    ['2026-01-01', 6],
  ],
};

const YEAR_QUERY = { datasetId: 2, dimensions: [{ field: 'created', timeGrain: 'YEAR' as const }], measures: [{ field: null, aggregation: 'COUNT' as const }], filters: [], sort: [] };

/** t1: process table; t2: yearly table (drillable); t3 text; t4 an unavailable report. */
function board(): Dashboard {
  const d = dashboard();
  return { ...d, reports: [d.reports[0], { ...d.reports[1], query: YEAR_QUERY }, d.reports[2]] };
}

const RUN: DashboardRun = {
  dashboardId: 1,
  versionNo: 1,
  tiles: [
    { tileId: 't1', reportId: 10, result: { ...RESULT, truncated: false, warnings: [] }, errorStatus: null, error: null },
    { tileId: 't2', reportId: 11, result: YEARLY, errorStatus: null, error: null },
  ],
  elapsedMillis: 5,
  executedAt: '2026-12-01T00:00:00Z',
};

function publicBoard(): EmbedDashboard {
  const d = board();
  return {
    id: 1,
    name: 'Ops overview',
    description: null,
    layout: d.version.layout,
    filters: d.version.filters,
    reports: d.reports,
    fields: [
      { datasetId: 2, name: 'proc_name', label: 'Process name', dataType: 'TEXT', masked: false },
      { datasetId: 3, name: 'proc_name', label: 'Other', dataType: 'TEXT', masked: false },
      { datasetId: 2, name: 'created', label: 'Created', dataType: 'DATE', masked: false },
    ],
  };
}

const PUBLIC_REPORT: EmbedReport = { id: 11, name: 'By year', description: null, datasetId: 2, visual: { type: 'TABLE', options: {} }, query: YEAR_QUERY, fields: [] };

function report(): Report {
  return {
    id: 11,
    workspaceId: 5,
    myRole: 'VIEWER',
    version: { id: 3, versionNo: 2, name: 'By year', description: 'd', datasetId: 2, visual: { type: 'TABLE', options: {} }, query: YEAR_QUERY, note: null, createdBy: 'a', createdAt: '', published: true },
    latestVersionNo: 2,
    publishedVersionNo: 2,
    createdBy: 'a',
    createdAt: '',
    updatedBy: 'a',
    updatedAt: '',
    publishedBy: 'a',
    publishedAt: '',
  };
}

describe('embed view helpers', () => {
  it('builds the view from a public dashboard and a signed-in dashboard', () => {
    const v = fromPublicDashboard(publicBoard());
    expect(v.lookups).toBeFalse();
    expect(v.fields.map((f) => f.label)).toEqual(['Created', 'Process name']);
    const s = fromDashboard(board(), [dataset()]);
    expect(s.lookups).toBeTrue();
    expect(s.name).toBe('Ops overview');
    expect(s.fields.some((f) => f.name === 'salary')).toBeFalse();
    expect(embedFields([])).toEqual([]);
  });

  it('shows one report as a full-width tile', () => {
    expect(reportTile(4)).toEqual(jasmine.objectContaining({ id: REPORT_TILE_ID, reportId: 4, w: 12 }));
    expect(reportRef(PUBLIC_REPORT)).toEqual(jasmine.objectContaining({ reportId: 11, available: true, versionNo: null, name: 'By year' }));
    expect(appUrl('reports', 3)).toBe('/reports/3');
  });
});

describe('EmbedBrowser', () => {
  let browser: EmbedBrowser;

  beforeEach(() => {
    browser = new EmbedBrowser();
    sessionStorage.removeItem('easybi.embed.signInAttempt');
  });

  it('remembers a sign-in attempt for one load', () => {
    expect(browser.consumeSignInAttempt()).toBeFalse();
    browser.markSignInAttempt();
    expect(browser.consumeSignInAttempt()).toBeTrue();
    expect(browser.consumeSignInAttempt()).toBeFalse();
  });

  it('reports a blocked pop-up, and finishes on the signed-in message from its own origin', () => {
    const open = spyOn(window, 'open').and.returnValue(null);
    const done = jasmine.createSpy('done');
    expect(browser.openSignIn(done)).toBeFalse();

    open.and.returnValue({ closed: false } as Window);
    expect(browser.openSignIn(done)).toBeTrue();
    expect(open).toHaveBeenCalledWith('/embed/signed-in', 'easybi-sign-in', jasmine.any(String));
    window.dispatchEvent(new MessageEvent('message', { origin: 'https://evil.example.com', data: { type: SIGNED_IN_MESSAGE } }));
    expect(done).not.toHaveBeenCalled();
    window.dispatchEvent(new MessageEvent('message', { origin: window.location.origin, data: { type: SIGNED_IN_MESSAGE } }));
    expect(done).toHaveBeenCalledTimes(1);
    window.dispatchEvent(new MessageEvent('message', { origin: window.location.origin, data: { type: SIGNED_IN_MESSAGE } }));
    expect(done).withContext('listener removed').toHaveBeenCalledTimes(1);
  });

  it('finishes when the sign-in window is closed', () => {
    jasmine.clock().install();
    try {
      const popup = { closed: false };
      spyOn(window, 'open').and.returnValue(popup as Window);
      const done = jasmine.createSpy('done');
      browser.openSignIn(done);
      jasmine.clock().tick(1000);
      expect(done).not.toHaveBeenCalled();
      popup.closed = true;
      jasmine.clock().tick(1000);
      expect(done).toHaveBeenCalledTimes(1);
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('tells its opener, on its own origin only', () => {
    const original = Object.getOwnPropertyDescriptor(window, 'opener');
    const post = jasmine.createSpy('postMessage');
    jasmine.clock().install();
    try {
      Object.defineProperty(window, 'opener', { value: null, configurable: true, writable: true });
      expect(browser.notifyOpener()).toBeFalse();
      Object.defineProperty(window, 'opener', { value: { postMessage: post }, configurable: true, writable: true });
      spyOn(window, 'close');
      expect(browser.notifyOpener()).toBeTrue();
      expect(post).toHaveBeenCalledWith({ type: SIGNED_IN_MESSAGE }, window.location.origin);
      jasmine.clock().tick(300);
      expect(window.close).toHaveBeenCalled();
    } finally {
      jasmine.clock().uninstall();
      if (original) Object.defineProperty(window, 'opener', original);
    }
  });
});

describe('embed pages', () => {
  let dashboards: jasmine.SpyObj<DashboardApi>;
  let reports: jasmine.SpyObj<ReportApi>;
  let shares: jasmine.SpyObj<ShareApi>;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let browser: jasmine.SpyObj<EmbedBrowser>;
  let authenticated: ReturnType<typeof signal<boolean>>;

  beforeEach(() => {
    dashboards = jasmine.createSpyObj<DashboardApi>('DashboardApi', ['get', 'run']);
    dashboards.get.and.returnValue(of(board()));
    dashboards.run.and.returnValue(of(RUN));
    reports = jasmine.createSpyObj<ReportApi>('ReportApi', ['get', 'run']);
    reports.get.and.returnValue(of(report()));
    reports.run.and.returnValue(of(YEARLY));
    shares = jasmine.createSpyObj<ShareApi>('ShareApi', ['publicDashboard', 'runPublicDashboard', 'publicReport', 'runPublicReport']);
    shares.publicDashboard.and.returnValue(of(publicBoard()));
    shares.runPublicDashboard.and.returnValue(of(RUN));
    shares.publicReport.and.returnValue(of(PUBLIC_REPORT));
    shares.runPublicReport.and.returnValue(of(YEARLY));
    const datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'values']);
    datasets.get.and.returnValue(of(dataset(2, [datasetField('proc_name', 'Process name'), datasetField('created', 'Created', { dataType: 'DATE' })])));
    datasets.values.and.returnValue(of({ field: 'proc_name', values: ['Alpha'], truncated: false, masked: false }));
    dialogs = fakeDialogs();
    browser = jasmine.createSpyObj<EmbedBrowser>('EmbedBrowser', ['openSignIn', 'reload', 'markSignInAttempt', 'consumeSignInAttempt', 'notifyOpener']);
    browser.consumeSignInAttempt.and.returnValue(false);
    authenticated = signal(true);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: DashboardApi, useValue: dashboards },
        { provide: ReportApi, useValue: reports },
        { provide: ShareApi, useValue: shares },
        { provide: DatasetApi, useValue: datasets },
        { provide: AuthService, useValue: { isAuthenticated: authenticated, roles: signal([]), user: signal(null), hasAnyRole: () => false } },
        { provide: DialogService, useValue: dialogs },
        { provide: EmbedBrowser, useValue: browser },
        { provide: AiStatusService, useValue: fakeAi() },
      ],
    });
  });

  async function settle<T>(fixture: ComponentFixture<T>): Promise<HTMLElement> {
    for (let i = 0; i < 4; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  async function click<T>(fixture: ComponentFixture<T>, target: Element | null, init: MouseEventInit = {}): Promise<void> {
    fixture.ngZone!.run(() => target!.dispatchEvent(new MouseEvent('click', { bubbles: true, ...init })));
    await settle(fixture);
  }

  describe('sign-in gate', () => {
    it('opens a top-level sign-in window and reloads when it is done', async () => {
      browser.openSignIn.and.callFake((done: () => void) => {
        done();
        return true;
      });
      const fixture = TestBed.createComponent(EmbedSignInComponent);
      fixture.componentRef.setInput('openUrl', '/dashboards/1');
      const el = await settle(fixture);
      expect(el.textContent).toContain('Sign in to see this dashboard');
      expect(el.querySelector('a')!.getAttribute('href')).toBe('/dashboards/1');
      el.querySelector('button')!.click();
      expect(browser.markSignInAttempt).toHaveBeenCalled();
      expect(browser.reload).toHaveBeenCalled();
    });

    it('says when the pop-up was blocked, or when the browser does not share the sign-in', async () => {
      browser.openSignIn.and.returnValue(false);
      const fixture = TestBed.createComponent(EmbedSignInComponent);
      fixture.componentRef.setInput('openUrl', '/reports/1');
      fixture.componentRef.setInput('noun', 'report');
      let el = await settle(fixture);
      el.querySelector('button')!.click();
      el = await settle(fixture);
      expect(el.textContent).toContain('The sign-in window was blocked');

      fixture.componentRef.setInput('blocked', true);
      el = await settle(fixture);
      expect(el.textContent).toContain('did not share your sign-in');
      expect(el.querySelector('button')).toBeNull();
    });

    it('tells the opener from the signed-in window', async () => {
      browser.notifyOpener.and.returnValue(true);
      let el = await settle(TestBed.createComponent(EmbedSignedInComponent));
      expect(el.textContent).toContain('Going back to the page that asked');
      browser.notifyOpener.and.returnValue(false);
      el = await settle(TestBed.createComponent(EmbedSignedInComponent));
      expect(el.textContent).toContain('You can close this window');
    });
  });

  describe('dashboard', () => {
    function create(token?: string) {
      const fixture = TestBed.createComponent(EmbedDashboardComponent);
      fixture.componentRef.setInput('dashboardId', 1);
      if (token) fixture.componentRef.setInput('token', token);
      return fixture;
    }

    function tiles<T>(fixture: ComponentFixture<T>): DashboardTileComponent[] {
      return fixture.debugElement.queryAll(By.directive(DashboardTileComponent)).map((d) => d.componentInstance);
    }

    it('SECURE: runs the published version as the signed-in viewer, with no app links or details', async () => {
      const fixture = create();
      const el = await settle(fixture);
      expect(dashboards.get).toHaveBeenCalledWith(1, 'PUBLISHED');
      expect(dashboards.run).toHaveBeenCalledWith(1, jasmine.objectContaining({ version: 'PUBLISHED' }));
      expect(shares.publicDashboard).not.toHaveBeenCalled();
      expect(el.querySelector('h1')!.textContent).toContain('Ops overview');
      expect(el.querySelectorAll('eb-dashboard-tile').length).toBe(4);
      expect(tiles(fixture).every((t) => t.embedded())).toBeTrue();
      expect(el.querySelector('a[href^="/reports"]')).toBeNull();
      expect(el.querySelector('eb-filter-editor')).not.toBeNull();
    });

    it('SECURE: asks to sign in first, without calling the API', async () => {
      authenticated.set(false);
      const el = await settle(create());
      expect(el.querySelector('eb-embed-sign-in')).not.toBeNull();
      expect(dashboards.get).not.toHaveBeenCalled();
    });

    it('PUBLIC: shows pages as tabs, runs the page shown and drills a tile along a hierarchy', async () => {
      const b = publicBoard();
      const geoReport = { ...b.reports[0], query: { ...YEAR_QUERY, dimensions: [{ field: 'proc_name', timeGrain: null }] }, visual: { type: 'TABLE' as const, options: {} } };
      shares.publicDashboard.and.returnValue(
        of({
          ...b,
          layout: {
            pages: [
              { id: 'p1', name: 'One', tiles: [b.layout.tiles![0]] },
              { id: 'p2', name: 'Two', tiles: [b.layout.tiles![2]] },
            ],
          },
          reports: [geoReport, b.reports[1], b.reports[2]],
          fields: [...b.fields, { datasetId: 2, name: 'priority', label: 'Priority', dataType: 'TEXT', masked: false }],
          hierarchies: [{ datasetId: 2, name: 'Work', levels: ['proc_name', 'priority'] }],
        }),
      );
      authenticated.set(false);
      const fixture = create('ebe_tok');
      fixture.componentRef.setInput('page', 'p2');
      const el = await settle(fixture);
      expect(shares.runPublicDashboard).toHaveBeenCalledWith(1, 'ebe_tok', jasmine.objectContaining({ pageId: 'p2' }));
      expect(el.querySelectorAll('[role="tab"]').length).toBe(2);
      expect(el.querySelectorAll('eb-dashboard-tile').length).toBe(1);

      fixture.ngZone!.run(() => el.querySelector<HTMLButtonElement>('[role="tab"]')!.click());
      await settle(fixture);
      expect(shares.runPublicDashboard.calls.mostRecent().args[2].pageId).toBe('p1');
      const tile = tiles(fixture)[0];
      expect(tile.drill()).not.toBeNull();
      fixture.ngZone!.run(() => tile.drillDown.emit({ values: [{ column: RESULT.columns[0], value: 'Alpha' }], label: 'Alpha' }));
      await settle(fixture);
      expect(shares.runPublicDashboard.calls.mostRecent().args[2].drills).toEqual([
        { tileId: 't1', field: 'proc_name', hierarchy: 'Work', level: 'priority', filters: [{ field: 'proc_name', operator: 'EQ', values: ['Alpha'] }] },
      ]);
      fixture.ngZone!.run(() => el.querySelectorAll<HTMLButtonElement>('[role="tab"]')[1].click());
      await settle(fixture);
      expect(shares.runPublicDashboard.calls.mostRecent().args[2].drills).withContext('drills stay on their page').toBeUndefined();
    });

    it('PUBLIC: loads and runs through the token endpoints only, even when signed out', async () => {
      authenticated.set(false);
      const fixture = create('ebe_tok');
      const el = await settle(fixture);
      expect(shares.publicDashboard).toHaveBeenCalledWith(1, 'ebe_tok');
      expect(shares.runPublicDashboard).toHaveBeenCalledWith(1, 'ebe_tok', jasmine.objectContaining({ version: 'PUBLISHED' }));
      expect(dashboards.get).not.toHaveBeenCalled();
      expect(dashboards.run).not.toHaveBeenCalled();
      expect(el.querySelector('eb-embed-sign-in')).toBeNull();
      expect(el.textContent).toContain('Ops overview');
    });

    it('says a revoked or expired token is not valid, and a SECURE miss may be unpublished', async () => {
      shares.publicDashboard.and.returnValue(throwError(() => new ApiError(404, 'Not found')));
      let el = await settle(create('ebe_old'));
      expect(el.textContent).toContain('This dashboard is not available');
      expect(el.textContent).toContain('expired or been revoked');

      dashboards.get.and.returnValue(throwError(() => new ApiError(404, 'Not found')));
      el = await settle(create());
      expect(el.textContent).toContain('It may not be published');
    });

    it('shows a banner when the run fails, and an empty state without tiles', async () => {
      dashboards.run.and.returnValue(throwError(() => new ApiError(500, 'down')));
      let el = await settle(create());
      expect(el.textContent).toContain('The data could not be loaded');

      const d = board();
      dashboards.get.and.returnValue(of({ ...d, version: { ...d.version, layout: { tiles: [] }, filters: [] } }));
      el = await settle(create());
      expect(el.textContent).toContain('This dashboard is empty');
    });

    it('cross-filters from a clicked value, clears it by chip and Escape, and drills a date tile', async () => {
      const fixture = create('ebe_tok');
      let el = await settle(fixture);
      const last = () => shares.runPublicDashboard.calls.mostRecent().args[2];

      await click(fixture, el.querySelectorAll('eb-dashboard-tile')[0].querySelector('.cell-btn'));
      expect(last().crossFilters).toEqual([{ sourceTileId: 't1', filters: [{ field: 'proc_name', operator: 'IN', values: ['Alpha'] }] }]);
      el = fixture.nativeElement;
      expect(el.textContent).toContain('Process: Alpha');
      await click(fixture, el.querySelector('.chip__x'));
      expect(last().crossFilters).toBeUndefined();

      await click(fixture, el.querySelectorAll('eb-dashboard-tile')[0].querySelector('.cell-btn'));
      const runs = shares.runPublicDashboard.calls.count();
      fixture.ngZone!.run(() => document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })));
      await settle(fixture);
      expect(shares.runPublicDashboard.calls.count()).toBe(runs + 1);
      expect(last().crossFilters).toBeUndefined();
      fixture.ngZone!.run(() => document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })));
      await settle(fixture);
      expect(shares.runPublicDashboard.calls.count()).withContext('nothing to clear').toBe(runs + 1);

      const dateTile = el.querySelectorAll('eb-dashboard-tile')[1];
      await click(fixture, dateTile.querySelector('[data-test="drill-mode"]'));
      await click(fixture, dateTile.querySelectorAll('.cell-btn')[1]);
      expect(last().drills).toEqual([
        { tileId: 't2', field: 'created', timeGrain: 'QUARTER', filters: [{ field: 'created', operator: 'GTE', values: ['2026-01-01'] }, { field: 'created', operator: 'LT', values: ['2027-01-01'] }] },
      ]);
      await click(fixture, dateTile.querySelector('[data-test="drill-expand"]'));
      expect(last().drills![0].timeGrain).toBe('MONTH');
      await click(fixture, dateTile.querySelector('[data-test="drill-up"]'));
      await click(fixture, dateTile.querySelector('[data-test="drill-up"]'));
      expect(last().drills).toBeUndefined();

      const tile = tiles(fixture)[0];
      fixture.ngZone!.run(() => tile.clearSelection.emit());
      fixture.ngZone!.run(() => tile.drillUp.emit()); // no drill on a table: nothing
      fixture.ngZone!.run(() => tile.expand.emit());
      await settle(fixture);
    });

    it('changes and clears a filter, refreshes, and opens a tile full screen', async () => {
      const fixture = create();
      const el = await settle(fixture);
      const c = fixture.componentInstance;
      fixture.ngZone!.run(() => c.changeFilter('f1', { field: 'proc_name', operator: 'IN', values: ['Beta'] }));
      await settle(fixture);
      await new Promise((r) => setTimeout(r, 450));
      await settle(fixture);
      expect(dashboards.run.calls.mostRecent().args[1]!.filters).toEqual([jasmine.objectContaining({ id: 'f1', values: ['Beta'] })]);
      fixture.ngZone!.run(() => c.clearFilter('f1'));
      await settle(fixture);
      expect(dashboards.run.calls.mostRecent().args[1]!.filters).toEqual([jasmine.objectContaining({ id: 'f1', values: [] })]);

      const runs = dashboards.run.calls.count();
      await click(fixture, el.querySelector('[aria-label="Refresh"]'));
      expect(dashboards.run.calls.count()).toBe(runs + 1);

      tiles(fixture)[0].fullscreen.emit();
      expect(dialogs.open).toHaveBeenCalledWith(TileFullscreenDialogComponent, jasmine.objectContaining({ title: 'Tasks' }), jasmine.any(Object));
      dialogs.open.calls.reset();
      tiles(fixture)[3].fullscreen.emit(); // unavailable report: nothing to show
      expect(dialogs.open).not.toHaveBeenCalled();
    });
  });

  describe('report', () => {
    function create(token?: string) {
      const fixture = TestBed.createComponent(EmbedReportComponent);
      fixture.componentRef.setInput('reportId', 11);
      if (token) fixture.componentRef.setInput('token', token);
      return fixture;
    }

    it('PUBLIC: drills a report along a hierarchy of its dataset', async () => {
      shares.publicReport.and.returnValue(
        of({
          ...PUBLIC_REPORT,
          query: { ...YEAR_QUERY, dimensions: [{ field: 'proc_name', timeGrain: null }] },
          fields: [
            { datasetId: 2, name: 'proc_name', label: 'Process', dataType: 'TEXT', masked: false },
            { datasetId: 2, name: 'priority', label: 'Priority', dataType: 'TEXT', masked: false },
          ],
          hierarchies: [{ datasetId: 2, name: 'Work', levels: ['proc_name', 'priority'] }],
        }),
      );
      authenticated.set(false);
      const fixture = create('ebe_r');
      await settle(fixture);
      const tile = fixture.debugElement.query(By.directive(DashboardTileComponent)).componentInstance as DashboardTileComponent;
      fixture.ngZone!.run(() => tile.drillDown.emit({ values: [{ column: RESULT.columns[0], value: 'Alpha' }], label: 'Alpha' }));
      await settle(fixture);
      expect(shares.runPublicReport).toHaveBeenCalledWith(11, 'ebe_r', {
        filters: [{ field: 'proc_name', operator: 'EQ', values: ['Alpha'] }],
        drill: { field: 'proc_name', hierarchy: 'Work', level: 'priority' },
      });
    });

    it('SECURE: runs the published report as the viewer', async () => {
      const fixture = create();
      const el = await settle(fixture);
      expect(reports.get).toHaveBeenCalledWith(11, 'PUBLISHED');
      expect(reports.run).toHaveBeenCalledWith(11, { filters: [], drill: null, version: 'PUBLISHED' });
      expect(el.querySelector('eb-dashboard-tile')).not.toBeNull();
      expect(fixture.debugElement.query(By.directive(DashboardTileComponent)).componentInstance.embedded()).toBeTrue();
    });

    it('PUBLIC: uses the token endpoints, drills down and up, and opens full screen', async () => {
      authenticated.set(false);
      const fixture = create('ebe_r');
      await settle(fixture);
      expect(shares.publicReport).toHaveBeenCalledWith(11, 'ebe_r');
      expect(shares.runPublicReport).toHaveBeenCalledWith(11, 'ebe_r', { filters: [], drill: null });
      expect(reports.get).not.toHaveBeenCalled();

      const tile = () => fixture.debugElement.query(By.directive(DashboardTileComponent)).componentInstance as DashboardTileComponent;
      fixture.ngZone!.run(() => tile().drillDown.emit({ values: [{ column: YEARLY.columns[0], value: '2026-01-01' }], label: '2026' }));
      await settle(fixture);
      const drilled = shares.runPublicReport.calls.mostRecent().args[2];
      expect(drilled.drill).toEqual({ field: 'created', timeGrain: 'QUARTER' });
      expect(drilled.filters!.length).toBe(2);
      fixture.ngZone!.run(() => tile().expand.emit());
      await settle(fixture);
      expect(shares.runPublicReport.calls.mostRecent().args[2].drill).toEqual({ field: 'created', timeGrain: 'MONTH' });
      fixture.ngZone!.run(() => tile().drillUp.emit());
      await settle(fixture);
      expect(shares.runPublicReport.calls.mostRecent().args[2].drill).toEqual({ field: 'created', timeGrain: 'QUARTER' });

      tile().fullscreen.emit();
      expect(dialogs.open).toHaveBeenCalledWith(TileFullscreenDialogComponent, jasmine.objectContaining({ title: 'By year' }), jasmine.any(Object));
    });

    it('asks to sign in, says when a token no longer works, and shows a failed run on the tile', async () => {
      authenticated.set(false);
      let el = await settle(create());
      expect(el.querySelector('eb-embed-sign-in')).not.toBeNull();
      expect(reports.get).not.toHaveBeenCalled();

      shares.publicReport.and.returnValue(throwError(() => new ApiError(404, 'Not found')));
      el = await settle(create('ebe_old'));
      expect(el.textContent).toContain('This report is not available');
      expect(el.textContent).toContain('expired or been revoked');

      authenticated.set(true);
      reports.get.and.returnValue(throwError(() => new ApiError(404, 'Not found')));
      el = await settle(create());
      expect(el.textContent).toContain('It may not be published');

      reports.get.and.returnValue(of(report()));
      reports.run.and.returnValue(throwError(() => new ApiError(500, 'down')));
      const fixture = create();
      el = await settle(fixture);
      expect(el.textContent).toContain('The data could not be loaded');
    });

    it('ignores drill gestures on a report without a date hierarchy', async () => {
      const r = report();
      reports.get.and.returnValue(of({ ...r, version: { ...r.version, query: { ...YEAR_QUERY, dimensions: [{ field: 'proc_name' }] } } }));
      reports.run.and.returnValue(of(RESULT));
      const fixture = create();
      await settle(fixture);
      const runs = reports.run.calls.count();
      const c = fixture.componentInstance;
      c.drillDown({ values: [{ column: RESULT.columns[0], value: 'Alpha' }], label: 'Alpha' });
      c.expand();
      c.drillUp();
      await settle(fixture);
      expect(reports.run.calls.count()).toBe(runs);
    });
  });
});
