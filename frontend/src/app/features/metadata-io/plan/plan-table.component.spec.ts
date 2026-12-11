import { ComponentFixture, TestBed } from '@angular/core/testing';
import { PlanRow } from '@core/api/metadata-io-models';
import { countsOf, planRow } from '../testing/metadata-fixtures';
import { PLAN_PAGE_SIZE, PlanTableComponent } from './plan-table.component';

describe('PlanTableComponent', () => {
  let fixture: ComponentFixture<PlanTableComponent>;
  let el: HTMLElement;

  function render(rows: PlanRow[]): void {
    fixture = TestBed.createComponent(PlanTableComponent);
    fixture.componentRef.setInput('rows', rows);
    fixture.componentRef.setInput('counts', countsOf(rows));
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const rows = () => Array.from(el.querySelectorAll<HTMLTableRowElement>('[data-test="plan-row"]'));
  const chip = (action: string) => el.querySelector<HTMLButtonElement>(`[data-test="count-${action}"]`)!;
  const status = () => el.querySelector('[role="status"]')?.textContent?.trim();

  it('shows every column, errors and conflicts first', () => {
    render([
      planRow({ row: 1, ref: 'net_revenue' }),
      planRow({ row: 2, ref: 'margin', action: 'UPDATE', changes: ['definition', 'synonyms'] }),
      planRow({ row: 3, ref: 'old', action: 'CONFLICT', reason: 'The term is deprecated' }),
      planRow({ row: 4, sheet: 'Mappings', objectType: 'MAPPING', ref: 'net_revenue → sales.orders', action: 'ERROR', reason: 'Unknown table' }),
    ]);
    const cells = rows().map((r) => Array.from(r.cells).map((c) => c.textContent!.trim()));
    expect(cells[0]).toEqual(['Mappings', '4', 'MAPPING', 'net_revenue → sales.orders', 'Error', 'Unknown table', '']);
    expect(cells[1][4]).toBe('Conflict');
    expect(cells[3]).toEqual(['Terms', '2', 'TERM', 'margin', 'Update', '', 'definition, synonyms']);
    expect(chip('CREATE').textContent).toContain('Create 1');
    expect(chip('UNCHANGED').disabled).toBeTrue();
    expect(status()).toBe('1–4 of 4 rows');
  });

  it('filters by action chips and text', () => {
    render([planRow({ row: 1 }), planRow({ row: 2, action: 'ERROR', reason: 'Unknown domain' }), planRow({ row: 3, action: 'UPDATE', ref: 'margin' })]);
    chip('ERROR').click();
    fixture.detectChanges();
    expect(chip('ERROR').getAttribute('aria-pressed')).toBe('true');
    expect(rows().map((r) => r.dataset['action'])).toEqual(['ERROR']);
    chip('UPDATE').click();
    fixture.detectChanges();
    expect(rows().length).toBe(2);
    chip('ERROR').click();
    chip('UPDATE').click();
    fixture.detectChanges();
    expect(rows().length).toBe(3);
    const input = el.querySelector<HTMLInputElement>('input[type="search"]')!;
    input.value = 'MARGIN';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(rows().map((r) => r.cells[3].textContent)).toEqual(['margin']);
    input.value = 'nothing like it';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(el.textContent).toContain('No rows match the filter.');
  });

  it('pages long plans and starts over on a new plan', () => {
    const many = Array.from({ length: PLAN_PAGE_SIZE + 5 }, (_, i) => planRow({ row: i + 1, action: 'UNCHANGED' }));
    render(many);
    expect(rows().length).toBe(PLAN_PAGE_SIZE);
    expect(status()).toBe('1–50 of 55 rows');
    const prev = el.querySelector<HTMLButtonElement>('[data-test="plan-prev"]')!;
    const next = el.querySelector<HTMLButtonElement>('[data-test="plan-next"]')!;
    expect(prev.disabled).toBeTrue();
    next.click();
    fixture.detectChanges();
    expect(rows().length).toBe(5);
    expect(status()).toBe('51–55 of 55 rows');
    expect(next.disabled).toBeTrue();
    fixture.componentInstance.go(9);
    fixture.detectChanges();
    expect(fixture.componentInstance.page()).toBe(1);
    prev.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.page()).toBe(0);

    fixture.componentInstance.go(1);
    fixture.componentInstance.toggle('UNCHANGED');
    expect(fixture.componentInstance.page()).toBe(0);
    fixture.componentRef.setInput('rows', [planRow()]);
    fixture.detectChanges();
    expect(fixture.componentInstance.selected()).toEqual([]);
    expect(rows().length).toBe(1);
  });

  it('says when the file has no rows', () => {
    render([]);
    expect(el.textContent).toContain('The file has no rows.');
    expect(status()).toBeUndefined();
  });
});
