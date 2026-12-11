import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed, fakeAsync, flush, tick } from '@angular/core/testing';
import { CatalogApi } from '@core/api/catalog-api.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { Dataset, DatasetListItem } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { term } from '../testing/glossary-fixtures';
import { MappingDialogComponent } from './mapping-dialog.component';

const DATASET = { id: 4, name: 'Sales', workspaceName: 'Finance' } as DatasetListItem;

describe('MappingDialogComponent', () => {
  let fixture: ComponentFixture<MappingDialogComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<GlossaryApi>;
  let catalog: jasmine.SpyObj<CatalogApi>;
  let datasets: jasmine.SpyObj<DatasetApi>;
  let ref: { close: jasmine.Spy };
  const updated = term({ version: 5 });

  beforeEach(() => {
    api = jasmine.createSpyObj<GlossaryApi>('GlossaryApi', ['addMapping']);
    api.addMapping.and.returnValue(of(updated));
    catalog = jasmine.createSpyObj<CatalogApi>('CatalogApi', ['search']);
    catalog.search.and.returnValue(
      of({
        query: 'ord',
        tables: [{ id: 85, schema: 'sales', name: 'orders', objectType: 'TABLE', description: null, rowEstimate: null, columnCount: 4, score: 1 }],
        columns: [{ id: 901, name: 'net', dataType: 'numeric', tableId: 85, schema: 'sales', table: 'orders' }],
      }),
    );
    datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['list', 'get']);
    datasets.list.and.returnValue(of([DATASET]));
    datasets.get.and.returnValue(of({ id: 4, fields: [{ name: 'amount', label: 'Amount' }] } as unknown as Dataset));
    ref = { close: jasmine.createSpy('close') };
    TestBed.configureTestingModule({
      providers: [
        { provide: GlossaryApi, useValue: api },
        { provide: CatalogApi, useValue: catalog },
        { provide: DatasetApi, useValue: datasets },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: { term: term() } },
      ],
    });
    fixture = TestBed.createComponent(MappingDialogComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  });

  function type(t: string): void {
    el.querySelector<HTMLButtonElement>(`[data-type="${t}"]`)!.click();
    tick(250);
    fixture.detectChanges();
  }
  function search(text: string): void {
    const input = el.querySelector<HTMLInputElement>('#mapping-search')!;
    input.value = text;
    input.dispatchEvent(new Event('input'));
    tick(250);
    fixture.detectChanges();
  }
  const options = () => Array.from(el.querySelectorAll<HTMLLIElement>('[data-test="mapping-option"]'));
  const submit = () => {
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
  };
  const save = () => el.querySelector<HTMLButtonElement>('button[type="submit"]')!;

  it('maps a table found through catalog search', fakeAsync(() => {
    expect(el.textContent).toContain('Type at least two characters.');
    expect(save().disabled).toBeTrue();
    search('o');
    expect(catalog.search).not.toHaveBeenCalled();
    search('ord');
    expect(catalog.search).toHaveBeenCalledWith('ord', 20);
    expect(options().map((o) => [o.querySelector('.label')!.textContent, o.querySelector('.eb-subtle')!.textContent])).toEqual([['sales.orders', '4 columns']]);
    options()[0].click();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="chosen"]')!.textContent).toContain('sales.orders');
    submit();
    expect(api.addMapping).toHaveBeenCalledWith(7, { targetType: 'TABLE', targetId: 85 }, { silent: true });
    expect(ref.close).toHaveBeenCalledWith(updated);
  }));

  it('maps a column, and shows a server refusal inline', fakeAsync(() => {
    type('COLUMN');
    search('net');
    expect(options()[0].textContent).toContain('sales.orders.net');
    options()[0].dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
    fixture.detectChanges();
    api.addMapping.and.returnValue(throwError(() => new ApiError(409, 'The term is already mapped to this column')));
    submit();
    expect(api.addMapping).toHaveBeenCalledWith(7, { targetType: 'COLUMN', targetId: 901 }, { silent: true });
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('already mapped');
    expect(ref.close).not.toHaveBeenCalled();
  }));

  it('maps a dataset from the datasets list', fakeAsync(() => {
    type('DATASET');
    expect(datasets.list).toHaveBeenCalledWith(null, null);
    expect(options()[0].textContent).toContain('Finance');
    options()[0].click();
    fixture.detectChanges();
    submit();
    expect(api.addMapping).toHaveBeenCalledWith(7, { targetType: 'DATASET', targetId: 4 }, { silent: true });
  }));

  it('maps a dataset field after choosing the field', fakeAsync(() => {
    type('DATASET_FIELD');
    search('sal');
    expect(datasets.list).toHaveBeenCalledWith(null, 'sal');
    options()[0].click();
    fixture.detectChanges();
    expect(datasets.get).toHaveBeenCalledWith(4);
    submit();
    expect(api.addMapping).not.toHaveBeenCalled();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Choose a field');
    const select = el.querySelector<HTMLSelectElement>('#mapping-field')!;
    select.value = 'amount';
    select.dispatchEvent(new Event('change'));
    submit();
    expect(api.addMapping).toHaveBeenCalledWith(7, { targetType: 'DATASET_FIELD', targetId: 4, field: 'amount' }, { silent: true });
  }));

  it('clears a choice, survives search failures and explains a missing choice', fakeAsync(() => {
    search('ord');
    options()[0].click();
    fixture.detectChanges();
    el.querySelector<HTMLButtonElement>('[data-test="chosen"] button')!.click();
    fixture.detectChanges();
    catalog.search.and.returnValue(throwError(() => new ApiError(500, 'x')));
    search('orde');
    expect(el.textContent).toContain('Nothing matches.');
    datasets.get.and.returnValue(throwError(() => new ApiError(404, 'Dataset not found')));
    type('DATASET_FIELD');
    options()[0].click();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Dataset not found');
    (fixture.componentInstance as unknown as { clearChoice(): void }).clearChoice();
    fixture.componentInstance.save();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Choose what the term maps to.');
    datasets.list.and.returnValue(throwError(() => new ApiError(500, 'x')));
    type('DATASET');
    expect(options().length).toBe(0);
    flush();
  }));
});
