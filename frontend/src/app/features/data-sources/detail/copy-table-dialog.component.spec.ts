import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ConnectionApi } from '@core/api/connection-api.service';
import { CatalogApi } from '@core/api/catalog-api.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { copiedTable, importRun } from '../testing/connection-fixtures';
import { CopyTableDialogComponent, CopyTableDialogData, rowLimitError } from './copy-table-dialog.component';

describe('rowLimitError', () => {
  it('wants a whole number within the server limit', () => {
    const limits = { maxRowLimit: 1000 };
    expect(rowLimitError(null, limits)).toBe('Enter a row limit.');
    expect(rowLimitError(Number.NaN, limits)).toBe('Enter a row limit.');
    expect(rowLimitError(0, limits)).toContain('whole number');
    expect(rowLimitError(1.5, limits)).toContain('whole number');
    expect(rowLimitError(1001, limits)).toBe('At most 1,000 rows.');
    expect(rowLimitError(1000, limits)).toBeNull();
  });
});

describe('CopyTableDialogComponent', () => {
  let fixture: ComponentFixture<CopyTableDialogComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConnectionApi>;
  let ref: { close: jasmine.Spy };
  const limits = { defaultRowLimit: 100000, maxRowLimit: 1000000, maxTotalMb: 2048, usedMb: 0 };

  function render(data: Partial<CopyTableDialogData> = {}): void {
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['copyTable']);
    ref = { close: jasmine.createSpy('close') };
    TestBed.configureTestingModule({
      providers: [
        { provide: ConnectionApi, useValue: api },
        { provide: CatalogApi, useValue: { search: () => of({ query: '', tables: [], columns: [] }) } },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: { connectionId: 7, connectionName: 'Sales DW', limits, existing: null, ...data } },
      ],
    });
    fixture = TestBed.createComponent(CopyTableDialogComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  function set(selector: string, value: string): void {
    const input = q<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }
  const submit = () => {
    q('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
  };

  it('needs a table first and starts with the default row limit', () => {
    render();
    expect(q('h2')!.textContent).toContain('Copy a table');
    expect(q<HTMLInputElement>('[data-test="copy-limit"]')!.value).toBe('100000');
    submit();
    expect(q('[data-test="copy-error"]')!.textContent).toContain('Choose a table to copy.');
    expect(api.copyTable).not.toHaveBeenCalled();
  });

  it('names the copy after the picked table until the user types a name', () => {
    render();
    const cmp = fixture.componentInstance;
    cmp.pick({ id: 21, schema: 'sales', name: 'Order Lines' });
    fixture.detectChanges();
    expect(q<HTMLInputElement>('[data-test="copy-name"]')!.value).toBe('order_lines');
    cmp.pick({ id: 22, schema: 'sales', name: 'customers' });
    fixture.detectChanges();
    expect(q<HTMLInputElement>('[data-test="copy-name"]')!.value).toBe('customers');
    set('[data-test="copy-name"]', 'my_customers');
    cmp.pick({ id: 23, schema: 'sales', name: 'orders' });
    fixture.detectChanges();
    expect(q<HTMLInputElement>('[data-test="copy-name"]')!.value).toBe('my_customers');
    cmp.pick(null);
  });

  it('checks the name and the row limit before copying', () => {
    render();
    fixture.componentInstance.pick({ id: 21, schema: 'sales', name: 'orders' });
    set('[data-test="copy-name"]', 'Bad Name');
    submit();
    expect(q('[data-test="copy-error"]')!.textContent).toContain('lower-case');
    set('[data-test="copy-name"]', '');
    submit();
    expect(q('[data-test="copy-error"]')!.textContent).toContain('Enter a name.');
    set('[data-test="copy-name"]', 'orders');
    set('[data-test="copy-limit"]', '2000000');
    submit();
    expect(q('[data-test="copy-error"]')!.textContent).toContain('At most 1,000,000 rows.');
    set('[data-test="copy-limit"]', '');
    submit();
    expect(q('[data-test="copy-error"]')!.textContent).toContain('Enter a row limit.');
    expect(api.copyTable).not.toHaveBeenCalled();
  });

  it('copies and closes with the run; a server error stays in the dialog', () => {
    render();
    fixture.componentInstance.pick({ id: 21, schema: 'sales', name: 'orders' });
    set('[data-test="copy-limit"]', '5000');
    api.copyTable.and.returnValue(throwError(() => new ApiError(400, 'The data store is full.')));
    submit();
    expect(api.copyTable).toHaveBeenCalledWith(7, { sourceTableId: 21, tableName: 'orders', rowLimit: 5000, schedule: jasmine.anything() });
    expect(q('[data-test="copy-error"]')!.textContent).toContain('The data store is full.');
    expect(q<HTMLButtonElement>('[data-test="copy-submit"]')!.disabled).toBeFalse();
    const run = importRun({ connectionId: 12, tableName: 'orders' });
    api.copyTable.and.returnValue(of(run));
    submit();
    expect(ref.close).toHaveBeenCalledWith(run);
  });

  it('copies an existing table again with its source, name and schedule fixed', () => {
    render({ existing: copiedTable({ rowLimit: 2500, schedule: { frequency: 'DAILY', time: '06:00', day: null, nextRunAt: null, schedulable: true, timeZone: null } }) });
    expect(q('h2')!.textContent).toContain('Copy “orders” again');
    expect(q<HTMLInputElement>('[data-test="copy-name"]')!.readOnly).toBeTrue();
    expect(q<HTMLInputElement>('[data-test="copy-limit"]')!.value).toBe('2500');
    expect(q('[data-test="copy-submit"]')!.textContent).toContain('Copy again');
    api.copyTable.and.returnValue(of(importRun()));
    submit();
    expect(api.copyTable).toHaveBeenCalledWith(7, jasmine.objectContaining({ sourceTableId: 21, tableName: 'orders', rowLimit: 2500 }));
  });
});
