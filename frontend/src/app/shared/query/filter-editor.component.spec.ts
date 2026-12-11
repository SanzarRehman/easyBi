import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { DatasetApi } from '@core/api/dataset-api.service';
import { QueryFilter } from '@core/api/models';
import { of } from 'rxjs';
import { FilterEditorComponent, FilterField } from './filter-editor.component';

const FIELDS: FilterField[] = [
  { name: 'proc', label: 'Process', dataType: 'TEXT', masked: false },
  { name: 'prio', label: 'Priority', dataType: 'NUMBER', masked: false },
  { name: 'created', label: 'Created', dataType: 'TIMESTAMP', masked: false },
  { name: 'done', label: 'Done', dataType: 'BOOLEAN', masked: false },
  { name: 'owner', label: 'Owner', dataType: 'TEXT', masked: true },
];

@Component({
  imports: [FilterEditorComponent],
  template: `<eb-filter-editor [fields]="fields" [(filter)]="filter" [datasetId]="datasetId" [emptyMeansAll]="all()" (remove)="removed = removed + 1" />`,
})
class HostComponent {
  fields = FIELDS;
  datasetId: number | null = 2;
  filter = signal<QueryFilter>({ field: 'proc', operator: 'IN', values: [] });
  all = signal(false);
  removed = 0;
}

describe('FilterEditorComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let host: HostComponent;
  let api: jasmine.SpyObj<DatasetApi>;
  let el: HTMLElement;

  beforeEach(() => {
    api = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['values']);
    api.values.and.returnValue(of({ field: 'proc', values: ['Alpha', 'Beta', null], truncated: true, masked: false }));
    TestBed.configureTestingModule({ providers: [{ provide: DatasetApi, useValue: api }] });
    fixture = TestBed.createComponent(HostComponent);
    host = fixture.componentInstance;
    el = fixture.nativeElement;
  });

  function editor(): FilterEditorComponent {
    return fixture.debugElement.query(By.directive(FilterEditorComponent)).componentInstance;
  }

  function selectById(suffix: string): HTMLSelectElement {
    return el.querySelector(`[id$="${suffix}"]`) as HTMLSelectElement;
  }

  it('looks up values for "is one of" and toggles them', fakeAsync(() => {
    fixture.detectChanges();
    tick(250);
    fixture.detectChanges();
    expect(api.values).toHaveBeenCalledWith(2, 'proc', null, 50);
    const options = el.querySelectorAll<HTMLInputElement>('[aria-label="Values of Process"] input');
    expect(options.length).toBe(3);
    expect(el.textContent).toContain('(Blank)');
    expect(el.textContent).toContain('More values exist');
    options[0].click();
    fixture.detectChanges();
    expect(host.filter().values).toEqual(['Alpha']);
    expect(el.textContent).not.toContain('not applied yet');
    (el.querySelector('[aria-label="Remove Alpha"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(host.filter().values).toEqual([]);
    expect(el.textContent).toContain('not applied yet');
  }));

  it('adds typed values with Enter and narrows lookups by prefix', fakeAsync(() => {
    fixture.detectChanges();
    tick(250);
    const search = el.querySelector('input[type="search"]') as HTMLInputElement;
    search.value = 'Gam';
    search.dispatchEvent(new Event('input'));
    tick(250);
    expect(api.values).toHaveBeenCalledWith(2, 'proc', 'Gam', 50);
    search.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
    fixture.detectChanges();
    expect(host.filter().values).toEqual(['Gam']);
    tick(250);
  }));

  it('switches field and operator, keeping the value shape valid', fakeAsync(() => {
    fixture.detectChanges();
    tick(250);
    selectById('-field').value = 'prio';
    selectById('-field').dispatchEvent(new Event('change'));
    fixture.detectChanges();
    tick(250);
    expect(host.filter().field).toBe('prio');
    selectById('-op').value = 'BETWEEN';
    selectById('-op').dispatchEvent(new Event('change'));
    fixture.detectChanges();
    const from = selectById('-v0') as unknown as HTMLInputElement;
    const to = selectById('-v1') as unknown as HTMLInputElement;
    from.value = '1';
    from.dispatchEvent(new Event('change'));
    to.value = '9';
    to.dispatchEvent(new Event('change'));
    expect(host.filter()).toEqual({ field: 'prio', operator: 'BETWEEN', values: [1, 9] });
    from.value = '';
    from.dispatchEvent(new Event('change'));
    expect(host.filter().values).toEqual([9]);
    tick(250);
  }));

  it('edits relative dates and booleans', fakeAsync(() => {
    host.filter.set({ field: 'created', operator: 'RELATIVE_DATE', values: [] });
    fixture.detectChanges();
    tick(250);
    selectById('-period').value = 'LAST_7_DAYS';
    selectById('-period').dispatchEvent(new Event('change'));
    expect(host.filter().values).toEqual(['LAST_7_DAYS']);
    host.filter.set({ field: 'done', operator: 'EQ', values: [] });
    fixture.detectChanges();
    tick(250);
    selectById('-bool').value = 'true';
    selectById('-bool').dispatchEvent(new Event('change'));
    expect(host.filter().values).toEqual([true]);
    expect(api.values).not.toHaveBeenCalledWith(2, 'done', jasmine.anything(), 50);
  }));

  it('shows "All values" for empty dashboard filters and never looks up masked fields', fakeAsync(() => {
    host.all.set(true);
    host.filter.set({ field: 'owner', operator: 'IS_NOT_NULL', values: [] });
    fixture.detectChanges();
    tick(250);
    expect(api.values).not.toHaveBeenCalled();
    host.filter.set({ field: 'proc', operator: 'IN', values: [] });
    fixture.detectChanges();
    tick(250);
    fixture.detectChanges();
    expect(el.textContent).toContain('All values');
    (el.querySelector('[aria-label="Remove filter on Process"]') as HTMLButtonElement).click();
    expect(host.removed).toBe(1);
  }));

  it('asks for a field when the filter field is unknown', fakeAsync(() => {
    host.filter.set({ field: 'gone', operator: 'IN', values: [] });
    fixture.detectChanges();
    tick(250);
    expect(el.querySelector('[aria-label="Filter on a field"]')).not.toBeNull();
    editor().setField('nope');
    expect(host.filter().field).toBe('gone');
  }));
});
