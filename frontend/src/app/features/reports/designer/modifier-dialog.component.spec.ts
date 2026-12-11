import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MeasureModifier } from '@core/api/models';
import { ModifierDialogComponent, ModifierDialogData } from './modifier-dialog.component';

describe('ModifierDialogComponent', () => {
  let fixture: ComponentFixture<ModifierDialogComponent>;
  let el: HTMLElement;
  let ref: { close: jasmine.Spy };

  function create(modifier: MeasureModifier | null, patch: Partial<ModifierDialogData> = {}): void {
    ref = { close: jasmine.createSpy('close') };
    const data: ModifierDialogData = {
      measure: 'Sum of Amount',
      modifier,
      numeric: true,
      dimensions: [
        { value: 'created__month', label: 'Created (month)' },
        { value: 'region', label: 'Region' },
      ],
      dateDimensions: ['created__month'],
      ...patch,
    };
    TestBed.configureTestingModule({
      imports: [ModifierDialogComponent],
      providers: [
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: data },
      ],
    });
    fixture = TestBed.createComponent(ModifierDialogComponent);
    el = fixture.nativeElement;
    fixture.detectChanges();
  }

  const radio = (type: string) => el.querySelector<HTMLInputElement>(`input[data-modifier="${type}"]`)!;
  const pick = (type: string) => {
    radio(type).click();
    fixture.detectChanges();
  };
  const select = (id: string, value: string) => {
    const s = el.querySelector<HTMLSelectElement>(`#${id}`)!;
    s.value = value;
    s.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  };
  const apply = () => el.querySelector<HTMLButtonElement>('[data-test="modifier-apply"]')!;

  it('offers percent of total within a dimension', () => {
    create(null);
    expect(el.querySelector('h2')!.textContent).toBe('Show Sum of Amount as');
    expect(el.querySelector<HTMLInputElement>('input[value=""]')!.checked).toBeTrue();
    pick('PERCENT_OF_TOTAL');
    expect(el.querySelector('.help')!.textContent).toContain('Shown as a percentage.');
    expect([...el.querySelectorAll('#modifier-within option')].map((o) => o.textContent!.trim())).toEqual(['The grand total', 'Each Created (month)', 'Each Region']);
    select('modifier-within', 'region');
    apply().click();
    expect(ref.close).toHaveBeenCalledWith({ modifier: { type: 'PERCENT_OF_TOTAL', partitionBy: ['region'] } });
  });

  it('ranks with a direction', () => {
    create({ type: 'RANK', direction: 'ASC', partitionBy: ['region'] });
    expect(radio('RANK').checked).toBeTrue();
    expect(el.querySelector('#modifier-within option')!.textContent!.trim()).toBe('All rows');
    expect(el.querySelector<HTMLSelectElement>('#modifier-direction')!.value).toBe('ASC');
    pick('DENSE_RANK');
    select('modifier-direction', 'DESC');
    select('modifier-within', '');
    expect(fixture.componentInstance.result()).toEqual({ type: 'DENSE_RANK' });
  });

  it('runs a total along a dimension, automatic by default', () => {
    create(null);
    pick('RUNNING_TOTAL');
    expect(el.querySelector('#modifier-within')).toBeNull();
    expect([...el.querySelectorAll('#modifier-along option')].map((o) => o.textContent!.trim())).toEqual(['Automatic', 'Created (month)', 'Region']);
    expect(fixture.componentInstance.result()).toEqual({ type: 'RUNNING_TOTAL' });
    select('modifier-along', 'region');
    expect(fixture.componentInstance.result()).toEqual({ type: 'RUNNING_TOTAL', along: 'region' });
  });

  it('compares periods along dates only', () => {
    create({ type: 'LAST_YEAR_PERCENT_CHANGE', along: 'created__month' });
    expect([...el.querySelectorAll('#modifier-along option')].map((o) => o.textContent!.trim())).toEqual(['Automatic', 'Created (month)']);
    expect(el.querySelector<HTMLSelectElement>('#modifier-along')!.value).toBe('created__month');
    pick('PREVIOUS_PERIOD_DIFFERENCE');
    expect(fixture.componentInstance.result()).toEqual({ type: 'PREVIOUS_PERIOD_DIFFERENCE', along: 'created__month' });
  });

  it('checks the moving average window', () => {
    create(null);
    pick('MOVING_AVERAGE');
    const periods = el.querySelector<HTMLInputElement>('#modifier-periods')!;
    expect(periods.value).toBe('3');
    periods.value = '1';
    periods.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(el.querySelector('.eb-field__error')!.textContent).toContain('From 2 to 366');
    expect(apply().disabled).toBeTrue();
    fixture.componentInstance.submit();
    expect(ref.close).not.toHaveBeenCalled();
    periods.value = '7';
    periods.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    apply().click();
    expect(ref.close).toHaveBeenCalledWith({ modifier: { type: 'MOVING_AVERAGE', periods: 7 } });
  });

  it('disables what the query cannot do, with the reason', () => {
    create(null, { dimensions: [], dateDimensions: [] });
    expect(radio('RUNNING_TOTAL').disabled).toBeTrue();
    expect(radio('PREVIOUS_PERIOD_VALUE').disabled).toBeTrue();
    expect(radio('RANK').disabled).toBeFalse();
    const reasons = [...el.querySelectorAll('.reason')].map((r) => r.textContent!.trim());
    expect(reasons).toContain('Needs a date on the axis');
    expect(reasons).toContain('Needs a field on the axis');
    TestBed.resetTestingModule();
    create(null, { numeric: false });
    expect(radio('RUNNING_TOTAL').disabled).toBeTrue();
    expect(el.querySelector('.reason')!.textContent!.trim()).toBe('Needs a numeric value');
  });

  it('removes the calculation, or cancels', () => {
    create({ type: 'RUNNING_TOTAL' });
    el.querySelector<HTMLInputElement>('input[value=""]')!.click();
    fixture.detectChanges();
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    expect(ref.close).toHaveBeenCalledWith({ modifier: null });
    [...el.querySelectorAll<HTMLButtonElement>('button')].find((b) => b.textContent!.trim() === 'Cancel')!.click();
    expect(ref.close).toHaveBeenCalledWith();
  });
});
