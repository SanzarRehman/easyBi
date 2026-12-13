import { ComponentFixture, TestBed } from '@angular/core/testing';
import { VisualType } from '@core/api/models';
import { ConditionalFormatting, RulesItem, ScaleItem, newItem } from '@shared/charts/conditional-format';
import { VisualOptions, defaultOptions } from '@shared/charts/visual-options';
import { CfColorComponent } from './cf-color.component';
import { ConditionalFormatPanelComponent } from './conditional-format-panel.component';
import { FormatPanelComponent } from './format-panel.component';

const MEASURES = [
  { value: 'amount__sum', label: 'Sum of Amount' },
  { value: 'row_count', label: 'Row count' },
];

describe('ConditionalFormatPanelComponent', () => {
  let fixture: ComponentFixture<ConditionalFormatPanelComponent>;
  let el: HTMLElement;
  let emitted: (ConditionalFormatting | null)[];

  function render(type: VisualType, value: ConditionalFormatting | null, measures = MEASURES): void {
    fixture = TestBed.createComponent(ConditionalFormatPanelComponent);
    fixture.componentRef.setInput('type', type);
    fixture.componentRef.setInput('value', value);
    fixture.componentRef.setInput('measures', measures);
    fixture.componentRef.setInput('palette', ['#6d4aff', 'rgb(0, 128, 0)', 'var(--x)']);
    emitted = [];
    fixture.componentInstance.valueChange.subscribe((v) => emitted.push(v));
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  function change(selector: string, value: string | boolean, root: ParentNode = el): void {
    const input = root.querySelector(selector) as HTMLInputElement;
    if (typeof value === 'boolean') input.checked = value;
    else input.value = value;
    input.dispatchEvent(new Event('change'));
  }

  const cf = (...items: ConditionalFormatting['items']): ConditionalFormatting => ({ v: 1, items, kpi: null });
  const last = () => emitted.at(-1)!;

  it('adds each kind of formatting for the first measure, previews nothing until there are values', () => {
    render('TABLE', null, []);
    expect(el.textContent).toContain('Add values to format them');
    render('TABLE', null);
    change('[data-test="cf-add"]', 'scale');
    expect(last().items[0]).toEqual(jasmine.objectContaining({ kind: 'scale', measure: 'amount__sum', colors: ['#ffffff', '#6d4aff'] }));
    change('[data-test="cf-add"]', 'nonsense');
    expect(emitted.length).toBe(1);
  });

  it('edits a colour scale: measure, colours, middle colour and fixed bounds', () => {
    render('MATRIX', cf(newItem('scale', 'amount__sum')));
    change('#cf-measure-0', 'row_count');
    expect(last().items[0].measure).toBe('row_count');
    (el.querySelectorAll('eb-cf-color')[0].querySelector('button.swatch') as HTMLButtonElement).click();
    expect((last().items[0] as ScaleItem).colors[0]).toBe('#6d4aff');
    change('input[type="checkbox"]', true);
    expect((last().items[0] as ScaleItem).mid).toEqual({ type: 'auto', value: null });
    expect((last().items[0] as ScaleItem).colors.length).toBe(3);
    change('#cf-min-0', '10');
    expect((last().items[0] as ScaleItem).min).toEqual({ type: 'number', value: 10 });
    change('#cf-max-0', '');
    expect((last().items[0] as ScaleItem).max).toEqual({ type: 'auto', value: null });

    render('MATRIX', cf({ ...newItem('scale', 'amount__sum'), mid: { type: 'auto', value: null }, colors: ['#000000', '#111111', '#ffffff'] } as ScaleItem));
    const pickers = el.querySelectorAll('eb-cf-color');
    expect(pickers.length).toBe(3);
    (pickers[1].querySelector('button.swatch') as HTMLButtonElement).click();
    expect((last().items[0] as ScaleItem).colors).toEqual(['#000000', '#6d4aff', '#ffffff']);
    change('input[type="checkbox"]', false);
    expect((last().items[0] as ScaleItem).colors).toEqual(['#000000', '#ffffff']);
  });

  it('edits rules: operator, values, colours, add and remove', () => {
    render('TABLE', cf(newItem('rules', 'amount__sum')));
    change('#cf-op-0-0', 'between');
    expect((last().items[0] as RulesItem).rules[0].op).toBe('between');
    render('TABLE', cf({ measure: 'amount__sum', kind: 'rules', rules: [{ op: 'between', value: 1, value2: null, background: null, font: null }] }));
    change('[aria-label="And"]', '9');
    expect((last().items[0] as RulesItem).rules[0].value2).toBe(9);
    change('[aria-label="Value"]', 'abc');
    expect((last().items[0] as RulesItem).rules[0].value).toBeNull();
    (el.querySelector('eb-cf-color button.none') as HTMLButtonElement).click();
    expect((last().items[0] as RulesItem).rules[0].background).toBeNull();
    (el.querySelectorAll('eb-cf-color')[1].querySelectorAll('button.swatch')[1] as HTMLButtonElement).click();
    expect((last().items[0] as RulesItem).rules[0].font).toBe('#6d4aff');
    const add = [...el.querySelectorAll('button')].find((b) => b.textContent!.includes('Add rule')) as HTMLButtonElement;
    add.click();
    expect((last().items[0] as RulesItem).rules.length).toBe(2);
    (el.querySelector('[aria-label="Remove rule"]') as HTMLButtonElement).click();
    expect((last().items[0] as RulesItem).rules.length).toBe(0);
    render('TABLE', cf({ measure: 'amount__sum', kind: 'rules', rules: [{ op: 'blank', value: null, value2: null, background: null, font: null }] }));
    expect(el.querySelector('[aria-label="Value"]')).toBeNull();
  });

  it('edits data bars and icons, and removes an item (none left: no formatting)', () => {
    render('TABLE', cf(newItem('bars', 'amount__sum'), newItem('icons', 'amount__sum')));
    change('[data-test="cf-item-0"] input[type="checkbox"]', false);
    expect(last().items[0]).toEqual(jasmine.objectContaining({ showValue: false }));
    (el.querySelectorAll('[data-test="cf-item-0"] eb-cf-color')[1].querySelector('button.swatch') as HTMLButtonElement).click();
    expect(last().items[0]).toEqual(jasmine.objectContaining({ negative: '#6d4aff' }));
    change('#cf-set-1', 'dots');
    expect(last().items[1]).toEqual(jasmine.objectContaining({ set: 'dots' }));
    change('#cf-low-1', '5');
    change('#cf-high-1', '7');
    expect(last().items[1]).toEqual(jasmine.objectContaining({ upper: 7 }));
    change('[data-test="cf-item-1"] input[type="checkbox"]', true);
    expect(last().items[1]).toEqual(jasmine.objectContaining({ reverse: true }));
    render('TABLE', cf(newItem('bars', 'gone')));
    expect(el.querySelector('#cf-measure-0 option[disabled]')).not.toBeNull();
    (el.querySelector('[aria-label="Remove Data bars"]') as HTMLButtonElement).click();
    expect(last()).toBeNull();
  });

  it('sets a KPI target rule', () => {
    render('KPI', null);
    change('[data-test="cf-kpi-toggle"]', true);
    expect(last()).toEqual({ v: 1, items: [], kpi: { target: 0, above: '#1f7a3a', below: '#c4222f' } });
    render('KPI', last());
    change('#cf-kpi-target', '250');
    expect(last().kpi!.target).toBe(250);
    (el.querySelectorAll('eb-cf-color')[1].querySelector('button.swatch') as HTMLButtonElement).click();
    expect(last().kpi!.below).toBe('#6d4aff');
    change('[data-test="cf-kpi-toggle"]', false);
    expect(last()).toBeNull();
  });
});

describe('CfColorComponent', () => {
  it('offers theme and traffic-light colours without repeats, and a custom colour', () => {
    const fixture = TestBed.createComponent(CfColorComponent);
    fixture.componentRef.setInput('palette', ['#1f7a3a', '#abc', 'not a colour']);
    fixture.componentRef.setInput('value', '#aabbcc');
    const out: (string | null)[] = [];
    fixture.componentInstance.valueChange.subscribe((v) => out.push(v));
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const swatches = [...el.querySelectorAll('button.swatch')];
    expect(swatches.map((s) => s.getAttribute('title'))).toEqual(['#1f7a3a', '#aabbcc', '#b7791f', '#c4222f', '#ffffff']);
    expect(swatches[1].getAttribute('aria-checked')).toBe('true');
    expect(el.querySelector('button.none')).toBeNull();
    const custom = el.querySelector('input[type="color"]') as HTMLInputElement;
    custom.value = '#123456';
    custom.dispatchEvent(new Event('change'));
    expect(out).toEqual(['#123456']);
    fixture.componentInstance.custom('nope');
    expect(out.length).toBe(1);
  });
});

describe('FormatPanelComponent: matrix, table and conditional formatting', () => {
  let fixture: ComponentFixture<FormatPanelComponent>;
  let el: HTMLElement;
  let emitted: VisualOptions[];

  function render(type: VisualType, options: VisualOptions = defaultOptions()): void {
    fixture = TestBed.createComponent(FormatPanelComponent);
    fixture.componentRef.setInput('type', type);
    fixture.componentRef.setInput('options', options);
    fixture.componentRef.setInput('measures', MEASURES);
    emitted = [];
    fixture.componentInstance.optionsChange.subscribe((o) => emitted.push(o));
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  function check(root: string, index: number, value: boolean): void {
    const input = el.querySelectorAll(`${root} input[type="checkbox"]`)[index] as HTMLInputElement;
    input.checked = value;
    input.dispatchEvent(new Event('change'));
  }

  it('switches matrix totals and has no legend for a matrix', () => {
    render('MATRIX');
    expect(el.querySelector('#fp-legend')).toBeNull();
    check('[data-test="matrix-format"]', 0, false);
    expect(emitted.at(-1)!.matrix).toEqual({ rowSubtotals: false, columnTotals: true, grandTotal: true });
    check('[data-test="matrix-format"]', 2, false);
    expect(emitted.at(-1)!.matrix!.grandTotal).toBeFalse();
    expect(el.querySelector('[data-test="table-format"]')).toBeNull();
    expect(el.querySelector('[data-test="cf-panel"]')).not.toBeNull();
  });

  it('switches the table total row, and stores or removes conditional formatting', () => {
    render('TABLE', { ...defaultOptions(), conditionalFormatting: { v: 1, items: [newItem('bars', 'amount__sum')], kpi: null } });
    check('[data-test="table-format"]', 0, true);
    expect(emitted.at(-1)!.table).toEqual({ totals: true });
    (el.querySelector('[aria-label="Remove Data bars"]') as HTMLButtonElement).click();
    expect('conditionalFormatting' in emitted.at(-1)!).toBeFalse();
    const add = el.querySelector('[data-test="cf-add"]') as HTMLSelectElement;
    add.value = 'icons';
    add.dispatchEvent(new Event('change'));
    expect(emitted.at(-1)!.conditionalFormatting!.items.length).toBe(2);
  });

  it('shows no conditional formatting for charts', () => {
    render('COLUMN');
    expect(el.querySelector('[data-test="cf-panel"]')).toBeNull();
  });
});
