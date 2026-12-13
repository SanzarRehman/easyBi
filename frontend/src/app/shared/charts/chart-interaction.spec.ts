import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { QueryResult, VisualSpec } from '@core/api/models';
import { provideEchartsCore } from 'ngx-echarts';
import { ChartComponent, PointClick, PointMenuChoice, PointMenuItem } from './chart.component';
import { ChartPoint, PointKey } from './chart-points';

const RESULT: QueryResult = {
  datasetId: 1,
  columns: [
    { name: 'state', label: 'State', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: 'state', aggregation: null, timeGrain: null },
    { name: 'city', label: 'City', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: 'city', aggregation: null, timeGrain: null },
    { name: 'row_count', label: 'Rows', role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: null, aggregation: 'COUNT', timeGrain: null },
  ],
  rows: [
    ['TX', 'Austin', 3],
    ['CA', 'Fresno', 5],
  ],
  rowCount: 2,
  truncated: false,
  warnings: [],
  appliedSecurity: { rowFilters: [], maskedFields: [], noRows: false, noRowsReason: null },
  sql: null,
  elapsedMillis: 1,
  executedAt: '',
};

@Component({
  imports: [ChartComponent],
  template: `<eb-chart
    [visual]="visual()"
    [result]="result()"
    [interactive]="interactive()"
    [selected]="selected()"
    [menuFor]="menuFor()"
    [clickOpensMenu]="clickOpensMenu()"
    [tablePoints]="tablePoints()"
    (pointClick)="clicks.push($event)"
    (pointMenu)="choices.push($event)"
  />`,
})
class HostComponent {
  visual = signal<VisualSpec>({ type: 'TABLE', options: {} });
  result = signal<QueryResult | null>(RESULT);
  interactive = signal(true);
  selected = signal<PointKey[]>([]);
  menuFor = signal<((p: ChartPoint) => PointMenuItem[]) | null>(() => [
    { id: 'drill', label: 'Drill down', icon: 'arrow-down' },
    { id: 'details', label: 'Show details' },
  ]);
  clickOpensMenu = signal(false);
  tablePoints = signal<'cell' | 'row'>('cell');
  clicks: PointClick[] = [];
  choices: PointMenuChoice[] = [];
}

describe('ChartComponent interactions', () => {
  let fixture: ComponentFixture<HostComponent>;
  let host: HostComponent;
  let el: HTMLElement;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideEchartsCore({ echarts: () => import('echarts') })] });
    fixture = TestBed.createComponent(HostComponent);
    host = fixture.componentInstance;
    el = fixture.nativeElement;
    fixture.detectChanges();
  });

  const cells = () => Array.from(el.querySelectorAll<HTMLButtonElement>('.cell-btn'));
  const menu = () => el.querySelector<HTMLElement>('[data-test="point-menu"]');
  const chart = () => fixture.debugElement.query(By.directive(ChartComponent)).componentInstance as unknown as Record<string, (e: unknown) => void>;

  it('makes dimension cells clickable and emits their point (Ctrl/Cmd adds)', () => {
    expect(cells().length).toBe(4); // two dimension columns × two rows; the measure stays text
    cells()[2].click();
    expect(host.clicks[0].point.label).toBe('CA');
    expect(host.clicks[0].additive).toBeFalse();
    cells()[3].dispatchEvent(new MouseEvent('click', { bubbles: true, metaKey: true }));
    expect(host.clicks[1].point.values[0].column.name).toBe('city');
    expect(host.clicks[1].additive).toBeTrue();
  });

  it('uses the whole row as the point in row mode, and marks selected rows', () => {
    host.tablePoints.set('row');
    host.selected.set([{ state: 'TX', city: 'Austin' }]);
    fixture.detectChanges();
    cells()[1].click();
    expect(host.clicks[0].point.label).toBe('TX · Austin');
    const rows = el.querySelectorAll('tbody tr');
    expect(rows[0].classList).not.toContain('is-dim');
    expect(rows[1].classList).toContain('is-dim');
    expect(cells()[0].getAttribute('aria-pressed')).toBe('true');
    expect(cells()[2].getAttribute('aria-pressed')).toBe('false');
  });

  it('opens the point menu on right-click, runs the chosen action and closes', () => {
    cells()[0].dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: 30, clientY: 40 }));
    fixture.detectChanges();
    expect(menu()).not.toBeNull();
    expect(menu()!.textContent).toContain('TX');
    expect(menu()!.style.left).toBe('30px');
    const items = menu()!.querySelectorAll<HTMLButtonElement>('[data-action]');
    expect(Array.from(items).map((b) => b.dataset['action'])).toEqual(['drill', 'details']);
    items[1].click();
    fixture.detectChanges();
    expect(host.choices).toEqual([jasmine.objectContaining({ action: 'details' })]);
    expect(host.choices[0].point.label).toBe('TX');
    expect(menu()).toBeNull();
  });

  it('opens the menu under a cell from the keyboard, and closes it with Escape or a click elsewhere', () => {
    cells()[0].focus();
    cells()[0].dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true }));
    fixture.detectChanges();
    expect(menu()).not.toBeNull();
    const escape = new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true });
    menu()!.dispatchEvent(escape);
    fixture.detectChanges();
    expect(menu()).toBeNull();
    expect(document.activeElement).toBe(cells()[0]);

    host.clickOpensMenu.set(true);
    fixture.detectChanges();
    cells()[2].click();
    fixture.detectChanges();
    expect(host.clicks.length).toBe(0);
    expect(menu()).not.toBeNull();
    menu()!.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
    fixture.detectChanges();
    expect(menu()).not.toBeNull();
    document.body.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
    fixture.detectChanges();
    expect(menu()).toBeNull();
  });

  it('offers no menu without actions, and nothing at all when not interactive', () => {
    host.menuFor.set(() => []);
    fixture.detectChanges();
    const event = new MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: 1, clientY: 1 });
    cells()[0].dispatchEvent(event);
    fixture.detectChanges();
    expect(menu()).toBeNull();
    expect(event.defaultPrevented).toBeFalse();
    host.interactive.set(false);
    fixture.detectChanges();
    expect(cells().length).toBe(0);
  });

  it('maps chart clicks to points and opens the menu on a chart right-click', () => {
    host.visual.set({ type: 'COLUMN', options: {} });
    fixture.detectChanges();
    const c = chart();
    c['onChartClick']({ componentType: 'series', seriesIndex: 1, dataIndex: 1, event: { event: new MouseEvent('click', { ctrlKey: true }) } });
    expect(host.clicks[0].point.label).toBe('CA · Fresno');
    expect(host.clicks[0].additive).toBeTrue();
    c['onChartClick']({ componentType: 'xAxis', seriesIndex: 0, dataIndex: 0 });
    c['onChartClick']({ componentType: 'series', seriesIndex: 5, dataIndex: 0 });
    expect(host.clicks.length).toBe(1);

    const native = new MouseEvent('contextmenu', { cancelable: true, clientX: 5000, clientY: 5000 });
    c['onChartMenu']({ componentType: 'series', seriesIndex: 0, dataIndex: 0, event: { event: native } });
    fixture.detectChanges();
    expect(native.defaultPrevented).toBeTrue();
    expect(menu()!.textContent).toContain('TX');
    expect(parseInt(menu()!.style.left, 10)).toBeLessThan(window.innerWidth);
    c['closeMenu'](undefined);
    fixture.detectChanges();
    expect(menu()).toBeNull();

    host.clickOpensMenu.set(true);
    fixture.detectChanges();
    c['onChartClick']({ componentType: 'series', seriesIndex: 0, dataIndex: 0, event: { event: new MouseEvent('click', { clientX: 10, clientY: 10 }) } });
    fixture.detectChanges();
    expect(menu()).not.toBeNull();
    host.result.set({ ...RESULT });
    fixture.detectChanges();
    expect(menu()).withContext('a new result closes the menu').toBeNull();
  });
});
