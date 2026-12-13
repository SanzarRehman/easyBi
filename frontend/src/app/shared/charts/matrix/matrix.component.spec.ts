import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { QueryResult, VisualSpec } from '@core/api/models';
import { provideEchartsCore } from 'ngx-echarts';
import { ChartComponent, PointClick, PointMenuChoice } from '../chart.component';
import { PointKey } from '../chart-points';
import { VisualOptions } from '../visual-options';
import { MatrixComponent, MatrixPointEvent } from './matrix.component';
import { PIVOT_RESULT, TREE_RESULT, pivotOptions, treeOptions } from './testing/matrix-fixtures';

describe('MatrixComponent', () => {
  let fixture: ComponentFixture<MatrixComponent>;
  let el: HTMLElement;
  let clicks: MatrixPointEvent[];
  let menus: MatrixPointEvent[];

  function render(result: QueryResult, options: VisualOptions, interactive = true, selected: PointKey[] = []): void {
    fixture = TestBed.createComponent(MatrixComponent);
    fixture.componentRef.setInput('result', result);
    fixture.componentRef.setInput('options', options);
    fixture.componentRef.setInput('interactive', interactive);
    fixture.componentRef.setInput('selected', selected);
    clicks = [];
    menus = [];
    fixture.componentInstance.pointClick.subscribe((e) => clicks.push(e));
    fixture.componentInstance.pointMenu.subscribe((e) => menus.push(e));
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const rowLabels = () => [...el.querySelectorAll('tbody th')].map((th) => th.textContent!.trim());
  const firstCells = () => [...el.querySelectorAll('tbody tr:first-child td')].map((td) => td.textContent!.trim());

  it('renders pivoted headers, values, the total column and the grand total', () => {
    render(PIVOT_RESULT, pivotOptions());
    const head = [...el.querySelectorAll('thead tr:first-child th')].map((th) => th.textContent!.trim());
    expect(head).toEqual(['Region', '2023', '2024', 'Total']);
    expect(rowLabels()).toEqual(['North', 'South', 'Total']);
    expect(firstCells()).toEqual(['10', '2', '20', '3', '15', '4']);
    expect(el.querySelector('tr.grand')).not.toBeNull();
    expect(el.querySelector('[data-test="matrix-expand-all"]')).toBeNull();
  });

  it('collapses and expands nodes, and all of them at once', () => {
    render(TREE_RESULT, treeOptions());
    expect(rowLabels()).toEqual(['North', 'Bree', 'Archet', 'South', 'Crickhollow', 'Total']);
    (el.querySelector('button.toggle') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(rowLabels()).toEqual(['North', 'South', 'Crickhollow', 'Total']);
    expect(el.querySelector('button.toggle')!.getAttribute('aria-expanded')).toBe('false');
    (el.querySelector('button.toggle') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(rowLabels().length).toBe(6);
    (el.querySelector('[data-test="matrix-collapse-all"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(rowLabels()).toEqual(['North', 'South', 'Total']);
    (el.querySelector('[data-test="matrix-expand-all"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(rowLabels().length).toBe(6);
  });

  it('sorts by a header: descending, ascending, then back to the report order', () => {
    render(TREE_RESULT, treeOptions());
    const sortBy = (key: string) => {
      (el.querySelector(`[data-sort="${key}"]`) as HTMLButtonElement).click();
      fixture.detectChanges();
    };
    sortBy('amount__sum');
    expect(rowLabels()[0]).toBe('South');
    expect(el.querySelector('th[aria-sort="descending"]')).not.toBeNull();
    sortBy('amount__sum');
    expect(rowLabels()[0]).toBe('North');
    expect(rowLabels()[1]).toBe('Bree');
    expect(el.querySelector('th[aria-sort="ascending"]')).not.toBeNull();
    sortBy('amount__sum');
    expect(rowLabels()).toEqual(['North', 'Bree', 'Archet', 'South', 'Crickhollow', 'Total']);
    sortBy('__row');
    expect(rowLabels()[1]).toBe('Archet');
    sortBy('__row');
    expect(rowLabels()[0]).toBe('South');
  });

  it('emits points for row headers and cells, and fades lines that are not selected', () => {
    render(PIVOT_RESULT, pivotOptions(), true, [{ region: 'South' }]);
    const header = el.querySelector('tbody tr:first-child th .cell-btn') as HTMLButtonElement;
    header.click();
    expect(clicks[0].point.values.map((v) => v.value)).toEqual(['North']);
    const cell = el.querySelector('tbody tr:first-child td:nth-of-type(3) .cell-btn') as HTMLButtonElement;
    cell.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true }));
    expect(menus[0].point.values.map((v) => v.value)).toEqual(['North', '2024-01-01']);
    cell.click();
    expect(clicks.length).toBe(2);
    const lines = el.querySelectorAll('tbody tr');
    expect(lines[0].classList).toContain('is-dim');
    expect(lines[1].classList).not.toContain('is-dim');
    expect(lines[1].querySelector('th .cell-btn')!.getAttribute('aria-pressed')).toBe('true');
  });

  it('shows plain text when not interactive, and conditional formatting marks', () => {
    const options = pivotOptions({
      conditionalFormatting: {
        v: 1,
        items: [
          { measure: 'amount__avg', kind: 'bars', positive: '#0000ff', negative: '#ff0000', showValue: false },
          { measure: 'customer__count_distinct', kind: 'icons', set: 'arrows', lower: 1, upper: 3, reverse: false },
        ],
        kpi: null,
      },
    });
    render(PIVOT_RESULT, options, false);
    expect(el.querySelector('.cell-btn')).toBeNull();
    expect(el.querySelectorAll('.databar').length).toBe(3);
    expect(el.querySelector('.value.bar-only')).not.toBeNull();
    expect(el.querySelector('[role="img"][aria-label="High"]')).not.toBeNull();
  });

  it('shows the notes of a cut or truncated result', () => {
    render({ ...TREE_RESULT, truncated: true }, treeOptions());
    expect(el.querySelector('[data-test="matrix-note"]')!.textContent).toContain('row limit');
  });
});

@Component({
  imports: [ChartComponent],
  template: `<eb-chart [visual]="visual()" [result]="result()" [interactive]="true" [menuFor]="menu" [clickOpensMenu]="opensMenu()" (pointClick)="clicks.push($event)" (pointMenu)="choices.push($event)" />`,
})
class HostComponent {
  visual = signal<VisualSpec>({ type: 'MATRIX', options: pivotOptions() as unknown as Record<string, unknown> });
  result = signal<QueryResult | null>(PIVOT_RESULT);
  opensMenu = signal(false);
  menu = () => [{ id: 'details', label: 'Show details' }];
  clicks: PointClick[] = [];
  choices: PointMenuChoice[] = [];
}

describe('ChartComponent with a matrix', () => {
  let fixture: ComponentFixture<HostComponent>;
  let host: HostComponent;
  let el: HTMLElement;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideEchartsCore({ echarts: () => import('echarts') })] });
    fixture = TestBed.createComponent(HostComponent);
    host = fixture.componentInstance;
    fixture.detectChanges();
    el = fixture.nativeElement;
  });

  it('renders the matrix and passes clicks on as point clicks', () => {
    expect(el.querySelector('eb-matrix')).not.toBeNull();
    const header = el.querySelector('tbody th .cell-btn') as HTMLButtonElement;
    header.dispatchEvent(new MouseEvent('click', { bubbles: true, ctrlKey: true }));
    expect(host.clicks.length).toBe(1);
    expect(host.clicks[0].additive).toBeTrue();
    expect(host.clicks[0].point.label).toBe('North');
  });

  it('opens the point menu on right-click and on click when asked to', () => {
    const cell = el.querySelector('tbody td .cell-btn') as HTMLButtonElement;
    cell.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: 20, clientY: 30 }));
    fixture.detectChanges();
    const item = el.querySelector('[data-action="details"]') as HTMLButtonElement;
    expect(item).not.toBeNull();
    item.click();
    fixture.detectChanges();
    expect(host.choices[0].action).toBe('details');
    expect(host.choices[0].point.values.map((v) => v.value)).toEqual(['North', '2023-01-01']);

    cell.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true }));
    fixture.detectChanges();
    expect(el.querySelector('[data-test="point-menu"]')).not.toBeNull();

    host.opensMenu.set(true);
    fixture.detectChanges();
    host.choices = [];
    (el.querySelector('tbody td .cell-btn') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(host.clicks.length).toBe(0);
    expect(el.querySelector('[data-test="point-menu"]')).not.toBeNull();
  });
});
