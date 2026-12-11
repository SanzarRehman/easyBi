import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ApiFieldError } from '@core/api/models';
import { WELL_SPECS, WellItem } from '@shared/charts/visual-options';
import { DesignerField } from '@shared/query/query-builder';
import { FIELDS, dataset, field } from '../testing/report-fixtures';
import { FieldListComponent, FieldPick } from './field-list.component';
import { ItemChange, WellComponent } from './well.component';

const MARGIN: DesignerField = { ...field('margin', 'Margin', { role: 'MEASURE', dataType: 'NUMBER', aggregation: 'SUM' }), calculated: 'ROW' };
const SHARE: DesignerField = { ...field('share', 'Share', { role: 'MEASURE', dataType: 'NUMBER', aggregation: 'NONE' }), calculated: 'AGGREGATE', adHoc: true };
const COLUMN_WELLS = WELL_SPECS.COLUMN;

/** Items of the open CDK menu (rendered in the overlay container). */
function menuItems(): HTMLButtonElement[] {
  return [...document.querySelectorAll<HTMLButtonElement>('.cdk-overlay-container [cdkmenuitem], .cdk-overlay-container .eb-menu__item')];
}

describe('WellComponent with formulas and "Show value as"', () => {
  let fixture: ComponentFixture<WellComponent>;
  let el: HTMLElement;
  let changes: ItemChange[];
  let configured: number[];

  function render(items: WellItem[], extra: { errors?: Record<number, string>; dimensions?: number; dateDimensions?: number; kind?: 'values' | 'category' } = {}): void {
    fixture = TestBed.createComponent(WellComponent);
    el = fixture.nativeElement;
    const spec = COLUMN_WELLS.find((s) => s.id === (extra.kind ?? 'values'))!;
    fixture.componentRef.setInput('spec', spec);
    fixture.componentRef.setInput('items', items);
    fixture.componentRef.setInput('fields', [...FIELDS, MARGIN, SHARE]);
    fixture.componentRef.setInput('errors', extra.errors ?? {});
    fixture.componentRef.setInput('modifierContext', { dimensions: extra.dimensions ?? 1, dateDimensions: extra.dateDimensions ?? 0, dimensionLabel: (n: string) => (n === 'proc_name' ? 'Process' : n) });
    changes = [];
    configured = [];
    fixture.componentInstance.changed.subscribe((c) => changes.push(c));
    fixture.componentInstance.configure.subscribe((i) => configured.push(i));
    fixture.detectChanges();
  }

  function openMenu(index = 0): HTMLButtonElement[] {
    el.querySelectorAll<HTMLButtonElement>('[data-test="measure-options"]')[index].click();
    fixture.detectChanges();
    return menuItems();
  }

  afterEach(() => document.querySelectorAll('.cdk-overlay-container').forEach((c) => (c.innerHTML = '')));

  it('marks formulas and hides the aggregation of an aggregate formula', () => {
    render([{ field: 'margin', aggregation: 'SUM' }, { field: 'share', aggregation: null }]);
    const chips = el.querySelectorAll('li.chip');
    expect(chips[0].querySelector('.fx')).not.toBeNull();
    expect(chips[0].querySelector('select')).not.toBeNull();
    expect(chips[1].getAttribute('data-chip')).toBe('share');
    expect(chips[1].querySelector('select')).toBeNull();
    expect(chips[1].querySelector('.label')!.textContent).toBe('Share');
  });

  it('picks a calculation from the menu, with defaults', () => {
    render([{ field: 'priority', aggregation: 'SUM' }]);
    const items = openMenu();
    expect(items[0].getAttribute('data-modifier')).toBe('NONE');
    items.find((b) => b.getAttribute('data-modifier') === 'MOVING_AVERAGE')!.click();
    expect(changes).toEqual([{ index: 0, patch: { modifier: { type: 'MOVING_AVERAGE', periods: 3 } } }]);
  });

  it('keeps the options of the current calculation, and removes it', () => {
    render([{ field: 'priority', aggregation: 'SUM', modifier: { type: 'RANK', direction: 'ASC', partitionBy: ['proc_name'] } }]);
    expect(el.querySelector('[data-test="modifier-badge"]')!.textContent).toContain('Rank (lowest first) within Process');
    openMenu()
      .find((b) => b.getAttribute('data-modifier') === 'RANK')!
      .click();
    expect(changes[0].patch.modifier).toEqual({ type: 'RANK', direction: 'ASC', partitionBy: ['proc_name'] });
    openMenu()
      .find((b) => b.getAttribute('data-modifier') === 'NONE')!
      .click();
    expect(changes[1].patch).toEqual({ modifier: null });
  });

  it('disables calculations the query cannot do, saying why', () => {
    render([{ field: 'owner', aggregation: 'MIN' }], { dimensions: 0 });
    const items = openMenu();
    const running = items.find((b) => b.getAttribute('data-modifier') === 'RUNNING_TOTAL')!;
    expect(running.getAttribute('aria-disabled')).toBe('true');
    expect(running.getAttribute('aria-label')).toMatch(/^Running total \(Needs a/);
    const previous = items.find((b) => b.getAttribute('data-modifier') === 'PREVIOUS_PERIOD_VALUE')!;
    expect(previous.textContent).toContain('Needs a numeric value');
    document.querySelectorAll('.cdk-overlay-container').forEach((c) => (c.innerHTML = ''));
    render([{ field: 'priority', aggregation: 'SUM' }], { dimensions: 1, dateDimensions: 0 });
    const again = openMenu().find((b) => b.getAttribute('data-modifier') === 'PREVIOUS_PERIOD_VALUE')!;
    expect(again.textContent).toContain('Needs a date on the axis');
  });

  it('asks the designer for more options from the menu and the badge', () => {
    render([{ field: 'priority', aggregation: 'SUM', modifier: { type: 'PERCENT_OF_TOTAL' } }]);
    openMenu()
      .find((b) => b.getAttribute('data-test') === 'modifier-more')!
      .click();
    el.querySelector<HTMLButtonElement>('[data-test="modifier-badge"]')!.click();
    expect(configured).toEqual([0, 0]);
  });

  it('shows a server error under its chip', () => {
    render([{ field: 'priority', aggregation: 'SUM' }], { errors: { 0: 'Running total needs a field on the axis' } });
    expect(el.querySelector('[data-test="well-error"]')!.textContent).toBe('Running total needs a field on the axis');
    expect(el.querySelector('li.chip')!.classList).toContain('invalid');
  });

  it('has no calculations on dimension wells', () => {
    render([{ field: 'proc_name' }], { kind: 'category' });
    expect(el.querySelector('[data-test="measure-options"]')).toBeNull();
    expect(el.querySelector('[data-test="modifier-badge"]')).toBeNull();
  });
});

describe('FieldListComponent formulas', () => {
  let fixture: ComponentFixture<FieldListComponent>;
  let el: HTMLElement;
  let picks: FieldPick[];
  let events: string[];

  function render(inputs: { formulas?: DesignerField[]; errors?: Record<string, ApiFieldError[]>; canEdit?: boolean; broken?: { name: string; label: string; message: string }[] } = {}): void {
    fixture = TestBed.createComponent(FieldListComponent);
    el = fixture.nativeElement;
    fixture.componentRef.setInput('dataset', dataset());
    fixture.componentRef.setInput('wells', COLUMN_WELLS);
    fixture.componentRef.setInput('formulas', inputs.formulas ?? [MARGIN, SHARE]);
    fixture.componentRef.setInput('formulaErrors', inputs.errors ?? {});
    fixture.componentRef.setInput('broken', inputs.broken ?? []);
    fixture.componentRef.setInput('canEdit', inputs.canEdit ?? true);
    picks = [];
    events = [];
    fixture.componentInstance.pick.subscribe((p) => picks.push(p));
    fixture.componentInstance.newFormula.subscribe(() => events.push('new'));
    fixture.componentInstance.editFormula.subscribe((n) => events.push(`edit ${n}`));
    fixture.componentInstance.removeFormula.subscribe((n) => events.push(`remove ${n}`));
    fixture.detectChanges();
  }

  afterEach(() => document.querySelectorAll('.cdk-overlay-container').forEach((c) => (c.innerHTML = '')));

  const group = () => el.querySelector('[data-test="formula-group"]');

  it('lists dataset and report formulas first, marked fx', () => {
    render();
    const rows = [...group()!.querySelectorAll('li.field')].map((r) => r.getAttribute('data-field'));
    expect(rows).toEqual(['margin', 'share']);
    expect(group()!.querySelector('[data-field="share"] .mine')!.textContent).toBe('report');
    expect(group()!.querySelector('[data-field="margin"] .mine')).toBeNull();
    el.querySelector<HTMLButtonElement>('[aria-label="Add Margin"]')!.click();
    expect(picks[0]).toEqual({ field: MARGIN, well: null });
  });

  it('only offers value wells for an aggregate formula, and edit / remove for report formulas', () => {
    render();
    el.querySelector<HTMLButtonElement>('[aria-label="Add Share to…"]')!.click();
    fixture.detectChanges();
    let items = menuItems().map((b) => b.textContent!.trim());
    expect(items).toEqual(['Add to Values', 'Edit formula…', 'Remove formula']);
    menuItems()[1].click();
    el.querySelector<HTMLButtonElement>('[aria-label="Add Share to…"]')!.click();
    fixture.detectChanges();
    menuItems()[2].click();
    el.querySelector<HTMLButtonElement>('[aria-label="Add Margin to…"]')!.click();
    fixture.detectChanges();
    items = menuItems().map((b) => b.textContent!.trim());
    expect(items.length).toBe(COLUMN_WELLS.length);
    menuItems()[0].click();
    expect(events).toEqual(['edit share', 'remove share']);
    expect(picks[0]).toEqual({ field: MARGIN, well: COLUMN_WELLS[0].id });
  });

  it('shows a formula error with a Fix button, and broken dataset formulas', () => {
    render({
      errors: { share: [{ code: 'UNKNOWN_FIELD', message: 'Unknown field gone', path: 'calculatedFields[0].expression', field: null, position: 4, length: 6 }] },
      broken: [{ name: 'old', label: 'Old formula', message: 'Unknown field x' }],
    });
    const error = el.querySelector('[data-test="field-formula-error"]')!;
    expect(error.textContent).toContain('Unknown field gone');
    error.querySelector('button')!.click();
    expect(events).toEqual(['edit share']);
    const broken = group()!.querySelector('[data-field="old"]')!;
    expect(broken.textContent).toContain('does not work');
    expect(broken.getAttribute('title')).toBe('Unknown field x');
  });

  it('adds a new formula, searches formulas too, and is read-only for viewers', () => {
    render();
    el.querySelector<HTMLButtonElement>('[data-test="new-formula"]')!.click();
    expect(events).toEqual(['new']);
    const search = el.querySelector<HTMLInputElement>('#eb-field-search')!;
    search.value = 'shar';
    search.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect([...group()!.querySelectorAll('li.field')].map((r) => r.getAttribute('data-field'))).toEqual(['share']);
    render({ formulas: [], canEdit: false });
    expect(group()).toBeNull();
    render({ formulas: [SHARE], canEdit: false, errors: { share: [{ code: 'X', message: 'Bad', path: null, field: null, position: null, length: null }] } });
    expect(el.querySelector('[data-test="new-formula"]')).toBeNull();
    expect(el.querySelector('[data-test="field-formula-error"] button')).toBeNull();
  });
});
