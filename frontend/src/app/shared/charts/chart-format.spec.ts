import { ComponentFixture, TestBed } from '@angular/core/testing';
import { QueryResult, VisualSpec } from '@core/api/models';
import { provideEchartsCore } from 'ngx-echarts';
import { ChartComponent } from './chart.component';
import { kpiModel, tableModel } from './chart-options';
import { TREE_RESULT, treeOptions } from './matrix/testing/matrix-fixtures';
import { VisualOptions, defaultOptions, emptyWells } from './visual-options';

const BARS_AND_RULES = {
  v: 1 as const,
  items: [
    { measure: 'amount__sum', kind: 'rules' as const, rules: [{ op: 'gte' as const, value: 5, value2: null, background: '#c4222f', font: null }] },
    { measure: 'amount__sum', kind: 'bars' as const, positive: '#0000ff', negative: '#ff0000', showValue: true },
  ],
  kpi: null,
};

function tableOptions(patch: Partial<VisualOptions> = {}): VisualOptions {
  return { ...treeOptions(), ...patch };
}

describe('tableModel with totals and conditional formatting', () => {
  it('adds the server total row only when asked for', () => {
    expect(tableModel(TREE_RESULT, tableOptions()).total).toBeNull();
    expect(tableModel(TREE_RESULT, tableOptions({ table: { totals: true } })).total).toEqual(['Total', '', '8']);
    expect(tableModel({ ...TREE_RESULT, totals: null }, tableOptions({ table: { totals: true } })).total).toBeNull();
  });

  it('formats measure cells and leaves the others alone', () => {
    const t = tableModel(TREE_RESULT, tableOptions({ conditionalFormatting: BARS_AND_RULES }));
    expect(t.formats[0][0]).toBeNull();
    expect(t.formats[0][2]!.background).toBeUndefined();
    expect(t.formats[0][2]!.bar!.width).toBeCloseTo(20, 5);
    expect(t.formats[2][2]!.background).toBe('#c4222f');
    expect(t.formats[2][2]!.color).toBe('#ffffff');
    expect(tableModel(TREE_RESULT, tableOptions()).formats).toEqual([]);
  });
});

describe('kpiModel colour by target', () => {
  const result = { columns: [TREE_RESULT.columns[2]], rows: [[120]] };
  const kpi = (target: number) => ({ ...defaultOptions(), wells: { ...emptyWells(), values: [{ field: 'amount', aggregation: 'SUM' as const }] }, conditionalFormatting: { v: 1 as const, items: [], kpi: { target, above: '#00aa00', below: '#aa0000' } } });

  it('is green at or above the target and red below it, and never on a masked value', () => {
    expect(kpiModel(result, kpi(100))!.color).toBe('#00aa00');
    expect(kpiModel(result, kpi(200))!.color).toBe('#aa0000');
    expect(kpiModel({ ...result, columns: [{ ...result.columns[0], masked: true }] }, kpi(100))!.color).toBeNull();
  });
});

describe('ChartComponent table and KPI formatting', () => {
  let fixture: ComponentFixture<ChartComponent>;
  let el: HTMLElement;

  function render(visual: VisualSpec, result: QueryResult): void {
    TestBed.configureTestingModule({ providers: [provideEchartsCore({ echarts: () => import('echarts') })] });
    fixture = TestBed.createComponent(ChartComponent);
    fixture.componentRef.setInput('visual', visual);
    fixture.componentRef.setInput('result', result);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  it('renders a total row and formatted cells in a table', () => {
    const options = tableOptions({ table: { totals: true }, conditionalFormatting: BARS_AND_RULES });
    render({ type: 'TABLE', options: options as unknown as Record<string, unknown> }, TREE_RESULT);
    expect([...el.querySelectorAll('[data-test="table-total"] td')].map((td) => td.textContent!.trim())).toEqual(['Total', '', '8']);
    const formatted = el.querySelectorAll('tbody tr')[2].querySelectorAll('td')[2] as HTMLElement;
    expect(formatted.style.background).toContain('rgb(196, 34, 47)');
    expect(el.querySelectorAll('.databar').length).toBe(3);
  });

  it('hides the value of a bar-only cell from sight but not from screen readers', () => {
    const options = tableOptions({ conditionalFormatting: { v: 1, items: [{ measure: 'amount__sum', kind: 'bars', positive: '#0000ff', negative: '#ff0000', showValue: false }], kpi: null } });
    render({ type: 'TABLE', options: options as unknown as Record<string, unknown> }, TREE_RESULT);
    expect(el.querySelectorAll('tbody .eb-visually-hidden').length).toBe(3);
  });

  it('colours the KPI value by its target', () => {
    const options = { ...defaultOptions(), conditionalFormatting: { v: 1, items: [], kpi: { target: 1, above: '#00aa00', below: '#aa0000' } } };
    render({ type: 'KPI', options: options as unknown as Record<string, unknown> }, { ...TREE_RESULT, columns: [TREE_RESULT.columns[2]], rows: [[5]] });
    expect((el.querySelector('[data-test="kpi-value"]') as HTMLElement).style.color).toBe('rgb(0, 170, 0)');
  });
});
