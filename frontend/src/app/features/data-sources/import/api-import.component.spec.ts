import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ApiError } from '@core/http/api-error';
import { SchemaCache } from '@features/catalog/schema-cache.service';
import { of, throwError } from 'rxjs';
import { TYPES, importRun, importedTable, preview, restConnection } from '../testing/connection-fixtures';
import { ApiImportComponent, tableNameFromPath, tableNameFromRequest } from './api-import.component';

describe('tableNameFromPath', () => {
  it('takes the last path segment as a table name', () => {
    expect(tableNameFromPath('/v2/Orders?page=1')).toBe('orders');
    expect(tableNameFromPath('/')).toBeNull();
    expect(tableNameFromPath('')).toBeNull();
  });

  it('names tables of Google Sheets, BigQuery and Athena after the table or tab', () => {
    expect(tableNameFromRequest({ path: '/v1/items' })).toBe('items');
    expect(tableNameFromRequest({ dataset: 'sales', table: 'Daily Orders' })).toBe('daily_orders');
    expect(tableNameFromRequest({ sheet: 'Budget 2026', gid: 7 })).toBe('budget_2026');
    expect(tableNameFromRequest({ gid: 7 })).toBeNull();
  });
});

describe('ApiImportComponent', () => {
  let fixture: ComponentFixture<ApiImportComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConnectionApi>;

  beforeEach(() => {
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['get', 'types', 'apiPreview', 'apiImport', 'run', 'table']);
    api.get.and.returnValue(of(restConnection()));
    api.types.and.returnValue(of(TYPES));
    api.apiPreview.and.returnValue(of(preview({ detected: {} })));
    api.apiImport.and.returnValue(of(importRun({ connectionId: 9, tableName: 'orders', trigger: 'MANUAL' })));
    api.run.and.returnValue(of(importRun({ connectionId: 9, tableName: 'orders', status: 'SUCCEEDED', rowsLoaded: 40, millis: 900 })));
    api.table.and.returnValue(of(importedTable({ tableName: 'orders', catalogTableId: null })));
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: ConnectionApi, useValue: api }, { provide: SchemaCache, useValue: { invalidate: () => undefined } }],
    });
  });

  function render(wizard?: string): void {
    fixture = TestBed.createComponent(ApiImportComponent);
    fixture.componentRef.setInput('id', '9');
    if (wizard) fixture.componentRef.setInput('wizard', wizard);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  function type(selector: string, value: string, event = 'input'): void {
    const input = q<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event(event));
    fixture.detectChanges();
  }
  function click(selector: string): void {
    q<HTMLButtonElement>(selector)!.click();
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
  }

  it('shows the request form from the type’s table fields', fakeAsync(() => {
    render('1');
    expect(q('h1')!.textContent).toContain('Import from Shop API');
    expect(q('code')!.textContent).toContain('https://shop.example.com/api');
    expect(q<HTMLSelectElement>('#req-method')!.value).toBe('GET');
    expect(q('#req-body')).toBeNull();
    expect(q('[aria-current="step"]')).not.toBeNull();
    expect(q('#api-columns-heading')).toBeNull();
  }));

  it('previews the request, then imports with a schedule and follows the run', fakeAsync(() => {
    render();
    type('#req-path', '/v2/orders');
    click('[data-test="api-preview"]');
    expect(api.apiPreview).toHaveBeenCalledWith(9, jasmine.objectContaining({ path: '/v2/orders', method: 'GET', recordsPath: '$' }));
    expect(el.textContent).toContain('3 columns and 2 sample records found');
    expect(q<HTMLInputElement>('#api-table')!.value).toBe('orders');
    type('#api-schedule-frequency', 'DAILY', 'change');
    type('#api-schedule-time', '07:30');
    click('[data-test="api-import"]');
    expect(api.apiImport).toHaveBeenCalledWith(9, {
      tableName: 'orders',
      request: jasmine.objectContaining({ path: '/v2/orders' }),
      columns: [],
      schedule: { frequency: 'DAILY', time: '07:30', day: null },
    });
    tick(1500);
    fixture.detectChanges();
    expect(q('eb-run-progress')!.textContent).toContain('Loaded 40 rows');
    expect(q('eb-run-progress a[href="/catalog?connectionId=9"]')).not.toBeNull();
    discardPeriodicTasks();
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Import another endpoint'))!.click();
    fixture.detectChanges();
    expect(q('#api-columns-heading')).toBeNull();
    expect(q<HTMLInputElement>('#req-path')!.value).toBe('/v2/orders');
  }));

  it('marks the preview stale when the request changes', fakeAsync(() => {
    render();
    click('[data-test="api-preview"]');
    expect(q<HTMLInputElement>('#api-table')!.value).toBe('api_data');
    type('#req-recordsPath', '$.items');
    expect(el.textContent).toContain('The request changed since this preview');
    expect(q<HTMLButtonElement>('[data-test="api-import"]')!.disabled).toBeTrue();
    click('[data-test="api-preview"]');
    expect(el.textContent).not.toContain('The request changed since this preview');
  }));

  it('shows preview and import errors', fakeAsync(() => {
    render();
    api.apiPreview.and.returnValue(throwError(() => new ApiError(400, 'The API answered 401 Unauthorized')));
    click('[data-test="api-preview"]');
    expect(q('[data-test="api-preview-error"]')!.textContent).toContain('401 Unauthorized');
    api.apiPreview.and.returnValue(of(preview()));
    click('[data-test="api-preview"]');
    expect(q('[data-test="api-preview-error"]')).toBeNull();
    api.apiImport.and.returnValue(throwError(() => new ApiError(400, 'Table name is taken')));
    click('[data-test="api-import"]');
    expect(q('[role="alert"]')!.textContent).toContain('Table name is taken');
  }));

  it('checks the request, table name and schedule before sending', fakeAsync(() => {
    render();
    type('#req-recordsPath', '');
    type('#req-method', 'POST', 'change');
    expect(q('#req-body')).not.toBeNull();
    type('#req-method', 'GET', 'change');
    // recordsPath falls back to its default, method is required: clear the select value through the model.
    click('[data-test="api-preview"]');
    expect(api.apiPreview).toHaveBeenCalledTimes(1);
    type('#api-table', '1bad');
    type('#api-schedule-frequency', 'DAILY', 'change');
    type('#api-schedule-time', '25:00');
    click('[data-test="api-import"]');
    expect(api.apiImport).not.toHaveBeenCalled();
    expect(el.textContent).toContain('Enter a time as HH:mm');
    expect(q('#api-table')!.getAttribute('aria-invalid')).toBe('true');
  }));

  it('shows an error state when the connection cannot be loaded', fakeAsync(() => {
    api.get.and.returnValue(throwError(() => new ApiError(404, 'Not found')));
    render();
    expect(el.textContent).toContain('Could not load this connection');
  }));
});
