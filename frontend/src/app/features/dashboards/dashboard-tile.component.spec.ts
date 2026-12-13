import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { DashboardReportRef, DashboardTile, ResultColumn, TileResult } from '@core/api/models';
import { PointClick } from '@shared/charts/chart.component';
import { ChartPoint, PointKey } from '@shared/charts/chart-points';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { DrillState, drillDown, initialDrill } from '@shared/query/drill';
import { DashboardTileComponent } from './dashboard-tile.component';
import { RESULT, fakeDialogs } from './testing/dashboard-fixtures';

const TILE: DashboardTile = { id: 't1', type: 'REPORT', reportId: 10, x: 0, y: 0, w: 6, h: 4, titleOverride: null, markdown: null };
const month: ResultColumn = { name: 'created__month', label: 'Created (Month)', role: 'DIMENSION', dataType: 'DATE', format: 'DATE', masked: false, field: 'created', aggregation: null, timeGrain: 'MONTH' };
const band: ResultColumn = { name: 'band', label: 'Band', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: 'band', aggregation: null, timeGrain: null };
const REPORT: DashboardReportRef = {
  reportId: 10,
  available: true,
  unavailableReason: null,
  name: 'Monthly',
  description: null,
  datasetId: 2,
  versionNo: 1,
  visual: { type: 'TABLE', options: {} },
  query: {
    datasetId: 2,
    dimensions: [{ field: 'created', timeGrain: 'MONTH' }, { field: 'band' }],
    measures: [],
    filters: [],
    sort: [],
    calculatedFields: [{ name: 'band', expression: 'IF([x] > 1, "a", "b")' }],
  },
};

@Component({
  imports: [DashboardTileComponent],
  template: `<eb-dashboard-tile
    [tile]="tile"
    [report]="report"
    [result]="result"
    [interactive]="true"
    [editing]="editing()"
    [embedded]="embedded()"
    [selected]="selected()"
    [drill]="drill()"
    (select)="selects.push($event)"
    (drillDown)="drills.push($event)"
    (details)="details.push($event)"
    (exportData)="exports.push($event)"
  />`,
})
class HostComponent {
  tile = TILE;
  report = REPORT;
  result: TileResult = { tileId: 't1', reportId: 10, result: { ...RESULT, columns: [month, band], rows: [['2026-03-01', 'a']] }, errorStatus: null, error: null };
  editing = signal(false);
  embedded = signal(false);
  selected = signal<PointKey[]>([]);
  drill = signal<DrillState | null>(initialDrill('TABLE', REPORT.query));
  selects: PointClick[] = [];
  drills: ChartPoint[] = [];
  details: ChartPoint[] = [];
  exports: string[] = [];
}

describe('DashboardTileComponent interactions', () => {
  let fixture: ComponentFixture<HostComponent>;
  let host: HostComponent;
  let tile: DashboardTileComponent;
  const dateOnly: ChartPoint = { values: [{ column: month, value: '2026-03-01' }], label: 'Mar 2026' };
  const both: ChartPoint = { values: [{ column: month, value: '2026-03-01' }, { column: band, value: 'a' }], label: 'Mar 2026 · a' };
  const formulaOnly: ChartPoint = { values: [{ column: band, value: 'a' }], label: 'a' };

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: DialogService, useValue: fakeDialogs() }] });
    fixture = TestBed.createComponent(HostComponent);
    host = fixture.componentInstance;
    fixture.detectChanges();
    tile = fixture.debugElement.query(By.directive(DashboardTileComponent)).componentInstance;
  });

  const call = <T>(name: string, ...args: unknown[]): T => (tile as unknown as Record<string, (...a: unknown[]) => T>)[name](...args);
  const actions = (p: ChartPoint) => call<{ id: string; label: string }[]>('menuFor', p);

  it('offers filter, drill and details for a point, leaving out report formulas', () => {
    expect(actions(both).map((a) => a.id)).toEqual(['select', 'drill', 'details']);
    expect(actions(formulaOnly).map((a) => a.id)).toEqual([]);
    host.selected.set([{ created__month: '2026-03-01' }]);
    fixture.detectChanges();
    expect(actions(dateOnly)[0].label).toBe('Clear selection');
    expect(actions({ values: [{ column: month, value: '2026-04-01' }], label: 'Apr' }).map((a) => a.id)).toEqual(['select', 'add', 'drill', 'details']);
  });

  it('selects the filterable part of a point, or drills into it in drill mode', () => {
    call('onPointClick', { point: both, additive: true });
    expect(host.selects[0].point.label).toBe('Mar 2026');
    expect(host.selects[0].additive).toBeTrue();
    call('onPointClick', { point: formulaOnly, additive: false });
    expect(host.selects.length).toBe(1);
    call('toggleDrillMode');
    call('onPointClick', { point: dateOnly, additive: false });
    expect(host.drills).toEqual([dateOnly]);
    call('onPointClick', { point: formulaOnly, additive: false });
    expect(host.drills.length).withContext('no date value: no drill').toBe(1);
  });

  it('runs the menu actions', () => {
    call('onPointMenu', { action: 'add', point: both });
    expect(host.selects[0]).toEqual(jasmine.objectContaining({ additive: true }));
    call('onPointMenu', { action: 'drill', point: dateOnly });
    expect(host.drills.length).toBe(1);
    call('onPointMenu', { action: 'details', point: both });
    expect(host.details[0].label).toBe('Mar 2026');
    call('onPointMenu', { action: 'details', point: formulaOnly });
    call('onPointMenu', { action: 'unknown', point: both });
    expect(host.details.length).toBe(1);
  });

  it('offers exporting the tile data as CSV or Excel from its menu', () => {
    const trigger = fixture.nativeElement.querySelector('[aria-label^="Actions for"]') as HTMLButtonElement;
    trigger.click();
    fixture.detectChanges();
    (document.querySelector('[data-test=tile-export-csv]') as HTMLButtonElement).click();
    trigger.click();
    fixture.detectChanges();
    (document.querySelector('[data-test=tile-export-xlsx]') as HTMLButtonElement).click();
    expect(host.exports).toEqual(['CSV', 'XLSX']);
  });

  it('stops offering drill at the finest level and hides interactions while editing', () => {
    host.drill.set(drillDown(initialDrill('TABLE', REPORT.query)!, '2026-03-01'));
    fixture.detectChanges();
    expect(actions({ values: [{ column: { ...month, name: 'created__day', timeGrain: 'DAY' }, value: '2026-03-02' }], label: '2 Mar' }).map((a) => a.id)).toEqual(['select', 'details']);
    expect(fixture.nativeElement.querySelector('[data-test="drill-trail"]').textContent).toContain('Mar 2026 › by day');
    host.editing.set(true);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-test="drill-toolbar"]')).toBeNull();
    expect(fixture.nativeElement.querySelector('.cell-btn')).toBeNull();
  });
  it('leaves out app links and "Show details" when embedded in another site', () => {
    const trigger = fixture.nativeElement.querySelector('[aria-label^="Actions for"]') as HTMLButtonElement;
    trigger.click();
    fixture.detectChanges();
    expect(document.querySelector('.eb-menu a[href="/reports/10"]')).not.toBeNull();
    trigger.click();
    fixture.detectChanges();

    host.embedded.set(true);
    fixture.detectChanges();
    expect(actions(both).map((a) => a.id)).toEqual(['select', 'drill']);
    trigger.click();
    fixture.detectChanges();
    expect(document.querySelector('.eb-menu')).not.toBeNull();
    expect(document.querySelector('.eb-menu a[href^="/reports"]')).toBeNull();
    trigger.click();
    fixture.detectChanges();
  });
});
