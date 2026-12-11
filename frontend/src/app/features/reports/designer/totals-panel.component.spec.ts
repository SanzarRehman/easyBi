import { ComponentFixture, TestBed } from '@angular/core/testing';
import { QueryHaving, QueryTopN } from '@core/api/models';
import { DimensionChoice, MeasureChoice } from '../report-analytics';
import { TotalsPanelComponent } from './totals-panel.component';

const MEASURES: MeasureChoice[] = [
  { value: 'amount__sum', label: 'Sum of Amount' },
  { value: 'amount__sum__percent_of_total', label: 'Sum of Amount (% of total)' },
  { value: '__rows__', label: 'Row count' },
];
const ONE_DIM: DimensionChoice[] = [{ value: 'region', label: 'Region' }];
const TWO_DIMS: DimensionChoice[] = [...ONE_DIM, { value: 'created__month', label: 'Created (month)' }];

describe('TotalsPanelComponent', () => {
  let fixture: ComponentFixture<TotalsPanelComponent>;
  let el: HTMLElement;
  let having: QueryHaving[][];
  let topN: (QueryTopN | null)[];

  function create(inputs: { having?: QueryHaving[]; topN?: QueryTopN | null; dimensions?: DimensionChoice[]; measures?: MeasureChoice[]; canEdit?: boolean } = {}): void {
    fixture = TestBed.createComponent(TotalsPanelComponent);
    el = fixture.nativeElement;
    fixture.componentRef.setInput('having', inputs.having ?? []);
    fixture.componentRef.setInput('topN', inputs.topN ?? null);
    fixture.componentRef.setInput('measures', inputs.measures ?? MEASURES);
    fixture.componentRef.setInput('dimensions', inputs.dimensions ?? ONE_DIM);
    fixture.componentRef.setInput('canEdit', inputs.canEdit ?? true);
    having = [];
    topN = [];
    fixture.componentInstance.havingChange.subscribe((h) => having.push(h));
    fixture.componentInstance.topNChange.subscribe((t) => topN.push(t));
    fixture.detectChanges();
  }

  function change(selector: string, value: string, event = 'change'): void {
    const c = el.querySelector<HTMLInputElement | HTMLSelectElement>(selector)!;
    c.value = value;
    c.dispatchEvent(new Event(event));
    fixture.detectChanges();
  }

  const top = (patch: Partial<QueryTopN> = {}): QueryTopN => ({ field: 'amount__sum', aggregation: null, n: 10, direction: 'TOP', partitionBy: [], others: false, ...patch });

  it('adds a condition on the first value', () => {
    create();
    expect(el.querySelector('[data-test="having-0"]')).toBeNull();
    el.querySelector<HTMLButtonElement>('[data-test="add-having"]')!.click();
    expect(having[0]).toEqual([{ field: 'amount__sum', aggregation: null, operator: 'GT', values: [] }]);
  });

  it('edits the value, operator and number of a condition', () => {
    create({ having: [{ field: 'amount__sum', aggregation: null, operator: 'BETWEEN', values: [1, 5] }] });
    expect(el.querySelectorAll('[data-test="having-0"] input[type="number"]').length).toBe(2);
    expect(el.querySelector<HTMLInputElement>('#having-value-0-1')!.value).toBe('5');
    change('#having-field-0', '__rows__');
    expect(having[0][0]).toEqual({ field: null, aggregation: 'COUNT', operator: 'BETWEEN', values: [1, 5] });
    change('#having-op-0', 'GT');
    expect(having[1][0]).toEqual({ field: 'amount__sum', aggregation: null, operator: 'GT', values: [1] });
    change('#having-value-0-0', '7', 'input');
    expect(having[2][0].values).toEqual(['7', 5]);
    el.querySelector<HTMLButtonElement>('[aria-label="Remove condition 1"]')!.click();
    expect(having[3]).toEqual([]);
  });

  it('says what an incomplete condition needs, and how percentages are written', () => {
    create({
      having: [
        { field: 'gone', aggregation: null, operator: 'GT', values: [1] },
        { field: 'amount__sum', aggregation: null, operator: 'GT', values: [] },
        { field: 'amount__sum__percent_of_total', aggregation: null, operator: 'GT', values: [0.2] },
        { field: 'amount__sum', aggregation: null, operator: 'IS_NULL', values: [] },
      ],
    });
    const notes = [...el.querySelectorAll('.cond .note')].map((n) => n.textContent!.trim());
    expect(notes).toEqual(['Pick a value of the visual — not applied yet.', 'Enter a number — not applied yet.', 'Percentages are fractions: 0.25 = 25%.']);
    expect(el.querySelector('#having-field-0 option')!.textContent).toBe('Pick a value…');
    expect(el.querySelectorAll('[data-test="having-3"] input[type="number"]').length).toBe(0);
  });

  it('shows a server error under its condition', () => {
    create({ having: [{ field: 'amount__sum', aggregation: null, operator: 'GT', values: [1] }] });
    fixture.componentRef.setInput('errors', { 0: 'Not a number' });
    fixture.detectChanges();
    expect(el.querySelector('[data-test="having-error"]')!.textContent).toBe('Not a number');
    expect(el.querySelector('#having-value-0-0')!.getAttribute('aria-invalid')).toBe('true');
  });

  it('turns top N on with the first value and off again', () => {
    create();
    const toggle = el.querySelector<HTMLInputElement>('[data-test="top-n-switch"]')!;
    toggle.click();
    expect(topN[0]).toEqual(top());
    create({ topN: top() });
    el.querySelector<HTMLInputElement>('[data-test="top-n-switch"]')!.click();
    expect(topN[0]).toBeNull();
  });

  it('ranks by row count when there is no value', () => {
    create({ measures: [] });
    fixture.componentInstance.toggleTopN(true);
    expect(topN[0]).toEqual(jasmine.objectContaining({ field: null, aggregation: 'COUNT' }));
    fixture.componentInstance.addHaving();
    expect(having.length).toBe(0);
    fixture.componentInstance.setTopN({ n: 3 });
    expect(topN.length).toBe(1);
  });

  it('edits direction, N, the value and Others', () => {
    create({ topN: top() });
    change('#topn-direction', 'BOTTOM');
    expect(topN[0]).toEqual(top({ direction: 'BOTTOM' }));
    change('#topn-n', '5', 'input');
    expect(topN[1]!.n).toBe(5);
    change('#topn-by', '__rows__');
    expect(topN[2]).toEqual(jasmine.objectContaining({ field: null, aggregation: 'COUNT' }));
    const others = el.querySelector<HTMLInputElement>('[data-test="top-n-others"]')!;
    expect(others.disabled).toBeFalse();
    expect(el.querySelector('#topn-others-hint')!.textContent).toContain('Sums and counts add up');
    others.click();
    expect(topN[3]!.others).toBeTrue();
    expect(el.querySelector<HTMLSelectElement>('#topn-within')!.disabled).toBeTrue();
  });

  it('explains why Others is off, and ranks within a group', () => {
    create({ topN: top({ others: true }), dimensions: TWO_DIMS });
    const others = el.querySelector<HTMLInputElement>('[data-test="top-n-others"]')!;
    expect(others.disabled).toBeTrue();
    expect(others.checked).toBeFalse();
    expect(el.querySelector('#topn-others-hint')!.textContent).toBe('Others needs exactly one field on the axis and legend together.');
    change('#topn-within', 'region');
    expect(topN[0]).toEqual(top({ partitionBy: ['region'], others: false }));
    fixture.componentRef.setInput('topN', top({ partitionBy: ['region'] }));
    fixture.detectChanges();
    expect(el.querySelector('#topn-others-hint')!.textContent).toBe('Others is not available when ranking within a group.');
    change('#topn-within', '');
    expect(topN[1]).toEqual(top({ partitionBy: [] }));
  });

  it('shows what keeps a top N from applying, and server errors', () => {
    create({ topN: top({ field: 'gone' }) });
    expect(el.querySelector('#topn-by option')!.textContent).toBe('Pick a value…');
    expect(el.querySelector('.topn .note:last-child')!.textContent).toContain('Pick the value to rank by — not applied yet.');
    fixture.componentRef.setInput('topNError', 'Too many rows');
    fixture.detectChanges();
    expect(el.querySelector('[data-test="top-n-error"]')!.textContent).toBe('Too many rows');
  });

  it('needs a field on the axis', () => {
    create({ dimensions: [] });
    expect(el.querySelector<HTMLInputElement>('[data-test="top-n-switch"]')!.disabled).toBeTrue();
    expect(el.querySelector('[data-test="top-n"]')!.textContent).toContain('Add a field to the axis');
  });

  it('is read-only for viewers', () => {
    create({ having: [{ field: 'amount__sum', aggregation: null, operator: 'GT', values: [1] }], topN: top(), canEdit: false });
    expect(el.querySelector('[data-test="add-having"]')).toBeNull();
    expect(el.querySelector<HTMLSelectElement>('#having-field-0')!.disabled).toBeTrue();
    expect(el.querySelector<HTMLInputElement>('#topn-n')!.readOnly).toBeTrue();
    expect(el.querySelector<HTMLInputElement>('[data-test="top-n-switch"]')!.disabled).toBeTrue();
  });
});
