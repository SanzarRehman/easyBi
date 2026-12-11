import { ComponentFixture, TestBed } from '@angular/core/testing';
import { QueryResult, VisualType } from '@core/api/models';
import { VisualOptions, defaultOptions } from '@shared/charts/visual-options';
import { RESULT } from '../testing/report-fixtures';
import { ResultNotesComponent } from '../result-notes.component';
import { FormatPanelComponent } from './format-panel.component';

describe('FormatPanelComponent', () => {
  let fixture: ComponentFixture<FormatPanelComponent>;
  let emitted: VisualOptions[];
  let el: HTMLElement;

  function render(type: VisualType, options: VisualOptions = defaultOptions(), series: { key: string; name: string }[] = []): void {
    fixture = TestBed.createComponent(FormatPanelComponent);
    fixture.componentRef.setInput('type', type);
    fixture.componentRef.setInput('options', options);
    fixture.componentRef.setInput('series', series);
    fixture.componentRef.setInput('palette', ['#111', '#222', '#333']);
    emitted = [];
    fixture.componentInstance.optionsChange.subscribe((o) => emitted.push(o));
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  function change(selector: string, value: string | boolean): void {
    const input = el.querySelector(selector) as HTMLInputElement;
    if (typeof value === 'boolean') input.checked = value;
    else input.value = value;
    input.dispatchEvent(new Event('change'));
  }

  it('edits title, legend, labels and number format without touching other options', () => {
    render('COLUMN');
    change('#fp-title', 'Tasks');
    expect(emitted.at(-1)!.title).toEqual({ show: true, text: 'Tasks' });
    change('#fp-legend', 'right');
    expect(emitted.at(-1)!.legend.position).toBe('right');
    change('#fp-style', 'currency');
    expect(emitted.at(-1)!.numberFormat.style).toBe('currency');
    change('#fp-decimals', '2');
    expect(emitted.at(-1)!.numberFormat.decimals).toBe(2);
    change('#fp-decimals', '');
    expect(emitted.at(-1)!.numberFormat.decimals).toBeNull();
    change('#fp-x', 'Month');
    change('#fp-y', '');
    expect(emitted.at(-1)!.axis.yTitle).toBeNull();
    expect(emitted.every((o) => o.v === 1)).toBeTrue();
  });

  it('shows currency only for the currency style and the axis section only for cartesian charts', () => {
    render('COLUMN', { ...defaultOptions(), numberFormat: { style: 'currency', decimals: null, currency: 'USD' } });
    change('#fp-currency', 'EUR');
    expect(emitted.at(-1)!.numberFormat.currency).toBe('EUR');
    render('PIE');
    expect(el.querySelector('#fp-x')).toBeNull();
    expect(el.querySelector('#fp-currency')).toBeNull();
    render('KPI');
    expect(el.querySelector('#fp-legend')).toBeNull();
  });

  it('picks and resets series colours', () => {
    render('LINE', defaultOptions(), [{ key: 'Alpha', name: 'Alpha' }]);
    const swatches = el.querySelectorAll<HTMLButtonElement>('[aria-label="Colour of Alpha"] button');
    expect(swatches.length).toBe(3);
    expect(swatches[0].getAttribute('aria-checked')).toBe('true');
    swatches[2].click();
    expect(emitted.at(-1)!.seriesColors).toEqual({ Alpha: 2 });
    Array.from(el.querySelectorAll('button'))
      .find((b) => b.textContent!.includes('Reset colours'))!
      .click();
    expect(emitted.at(-1)!.seriesColors).toEqual({});
  });
});

describe('ResultNotesComponent', () => {
  function render(result: QueryResult | null): HTMLElement {
    const fixture = TestBed.createComponent(ResultNotesComponent);
    fixture.componentRef.setInput('result', result);
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  it('shows nothing without a result', () => {
    expect(render(null).textContent!.trim()).toBe('');
  });

  it('explains row filters, masking, empty results, warnings and truncation', () => {
    const el = render({
      ...RESULT,
      rowCount: 1,
      truncated: true,
      warnings: ['Limit reached'],
      appliedSecurity: {
        noRows: true,
        noRowsReason: null,
        maskedFields: ['owner', 'email'],
        rowFilters: [{ table: 'tasks', column: 'region', attribute: 'region', allowedValueCount: 1 }],
      },
    } as QueryResult);
    expect(el.querySelector('[data-test="no-rows-banner"]')!.textContent).toContain('Access rules hide every row');
    expect(el.querySelector('[data-test="row-filter-banner"]')!.textContent).toContain('tasks.region');
    expect(el.querySelector('[data-test="row-filter-banner"]')!.textContent).toContain('1 allowed value');
    expect(el.querySelector('[data-test="masked-banner"]')!.textContent).toContain('2 masked fields');
    expect(el.querySelector('[data-test="warning-banner"]')!.textContent).toContain('Limit reached');
    expect(el.querySelector('[data-test="truncated"]')).not.toBeNull();
    expect(el.querySelector('[data-test="result-meta"]')!.textContent).toContain('1 row');
  });

  it('toggles the generated SQL', () => {
    const fixture = TestBed.createComponent(ResultNotesComponent);
    fixture.componentRef.setInput('result', RESULT);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const toggle = Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Show SQL'))!;
    expect(el.querySelector('#eb-result-sql')).toBeNull();
    toggle.click();
    fixture.detectChanges();
    expect(el.querySelector('#eb-result-sql')!.textContent).toContain('select 1');
    expect(toggle.getAttribute('aria-expanded')).toBe('true');
    expect(toggle.textContent).toContain('Hide SQL');
  });
});
