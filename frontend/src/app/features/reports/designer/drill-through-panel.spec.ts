import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { DrillThroughSettings, normalizeDrillThrough, normalizeOptions } from '@shared/charts/visual-options';
import { DrillThroughPanelComponent } from './drill-through-panel.component';

@Component({
  imports: [DrillThroughPanelComponent],
  template: `<eb-drill-through-panel [settings]="settings()" [fields]="fields" [canEdit]="true" (settingsChange)="settings.set($event)" />`,
})
class HostComponent {
  settings = signal<DrillThroughSettings | null>(null);
  fields = [
    { name: 'region', label: 'Region' },
    { name: 'status', label: 'Status' },
  ];
}

describe('drill-through settings', () => {
  it('reads stored settings: distinct field names, keep all filters by default', () => {
    expect(normalizeDrillThrough({ fields: ['a', 'a', 3, 'b'] })).toEqual({ fields: ['a', 'b'], keepAllFilters: true });
    expect(normalizeDrillThrough({ fields: ['a'], keepAllFilters: false })).toEqual({ fields: ['a'], keepAllFilters: false });
    expect(normalizeDrillThrough({ fields: [] })).toBeNull();
    expect(normalizeDrillThrough(null)).toBeNull();
    expect(normalizeOptions({ drillThrough: { fields: ['a'] } }).drillThrough).toEqual({ fields: ['a'], keepAllFilters: true });
    expect('drillThrough' in normalizeOptions({})).toBeFalse();
  });
});

describe('DrillThroughPanelComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let el: HTMLElement;

  beforeEach(() => {
    fixture = TestBed.createComponent(HostComponent);
    el = fixture.nativeElement;
    fixture.detectChanges();
  });

  function check(selector: string, on: boolean): void {
    const box = el.querySelector<HTMLInputElement>(selector)!;
    box.checked = on;
    box.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }

  it('turns the report into a target, edits its fields and keep-filters, and turns it off', () => {
    check('[data-test="drillthrough-enable"]', true);
    expect(fixture.componentInstance.settings()).toEqual({ fields: ['region'], keepAllFilters: true });
    el.querySelector<HTMLButtonElement>('[data-test="drillthrough-add"]')!.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.settings()!.fields).toEqual(['region', 'status']);
    expect(el.querySelector('[data-test="drillthrough-add"]')).toBeNull();
    const select = el.querySelector<HTMLSelectElement>('#dt-field-0')!;
    select.value = 'status';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(fixture.componentInstance.settings()!.fields).toEqual(['status', 'status']);
    check('[data-test="drillthrough-keep"]', false);
    expect(fixture.componentInstance.settings()!.keepAllFilters).toBeFalse();
    el.querySelector<HTMLButtonElement>('[aria-label="Remove Status"]')!.click();
    fixture.detectChanges();
    el.querySelector<HTMLButtonElement>('[aria-label="Remove Status"]')!.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.settings()).withContext('the last field off: not a target').toBeNull();
    check('[data-test="drillthrough-enable"]', true);
    check('[data-test="drillthrough-enable"]', false);
    expect(fixture.componentInstance.settings()).toBeNull();
  });
});
