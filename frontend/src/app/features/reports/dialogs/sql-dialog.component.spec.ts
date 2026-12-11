import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { QueryDefinition, QueryExplain } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { SqlDialogComponent, paramText } from './sql-dialog.component';

const QUERY: QueryDefinition = { datasetId: 2, dimensions: [], measures: [{ field: null, aggregation: 'COUNT' }], filters: [], sort: [], limit: 100 };

function explained(patch: Partial<QueryExplain> = {}): QueryExplain {
  return {
    datasetId: 2,
    dialect: 'POSTGRESQL',
    sql: 'select count(*) as "row_count" from s.t where t.region = :p0',
    params: { p0: 'North', p1: 3, p2: null, p3: ['a', 'b'] },
    columns: [],
    warnings: ['Masked columns are not shown'],
    appliedSecurity: { rowFilters: [], maskedFields: [], noRows: false, noRowsReason: null },
    ...patch,
  };
}

describe('paramText', () => {
  it('writes parameters so their type shows', () => {
    expect(paramText('x')).toBe("'x'");
    expect(paramText('')).toBe("''");
    expect(paramText(null)).toBe('NULL');
    expect(paramText(undefined)).toBe('NULL');
    expect(paramText(2.5)).toBe('2.5');
    expect(paramText(true)).toBe('true');
    expect(paramText([1, 'a'])).toBe('[1,"a"]');
  });
});

describe('SqlDialogComponent', () => {
  let fixture: ComponentFixture<SqlDialogComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<QueryApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let ref: jasmine.SpyObj<DialogRef<unknown>>;

  async function open(answer: ReturnType<QueryApi['explain']>): Promise<void> {
    api = jasmine.createSpyObj<QueryApi>('QueryApi', ['explain']);
    api.explain.and.returnValue(answer);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['warning']);
    ref = jasmine.createSpyObj<DialogRef<unknown>>('DialogRef', ['close']);
    TestBed.configureTestingModule({
      imports: [SqlDialogComponent],
      providers: [
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: { query: QUERY } },
        { provide: QueryApi, useValue: api },
        { provide: ToastService, useValue: toast },
      ],
    });
    fixture = TestBed.createComponent(SqlDialogComponent);
    el = fixture.nativeElement;
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const copyButton = () => el.querySelector<HTMLButtonElement>('[data-test="copy-sql"]')!;

  it('shows the SQL, dialect, parameters and warnings of the current query', async () => {
    await open(of(explained()));
    expect(api.explain).toHaveBeenCalledWith(QUERY);
    expect(el.querySelector('[data-test="sql-dialect"]')!.textContent).toBe('POSTGRESQL');
    expect(el.querySelector('[data-test="explain-sql"]')!.textContent).toContain(':p0');
    const rows = [...el.querySelectorAll('[data-test="explain-params"] tbody tr')].map((r) => [...r.querySelectorAll('td')].map((c) => c.textContent!.trim()).join(' '));
    expect(rows).toEqual([":p0 'North'", ':p1 3', ':p2 NULL', ':p3 ["a","b"]']);
    expect(el.textContent).toContain('Masked columns are not shown');
  });

  it('copies the SQL with its parameters as comments', async () => {
    await open(of(explained({ params: { p0: 'North' } })));
    const write = spyOn(navigator.clipboard, 'writeText').and.resolveTo();
    copyButton().click();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(write).toHaveBeenCalledWith(`select count(*) as "row_count" from s.t where t.region = :p0\n\n-- :p0 = 'North'\n`);
    expect(copyButton().textContent).toContain('Copied');
  });

  it('says when there are no parameters, and when the browser blocks copying', async () => {
    await open(of(explained({ params: {}, warnings: [] })));
    expect(el.textContent).toContain('No parameters.');
    expect(el.querySelector('[data-test="explain-params"]')).toBeNull();
    const write = spyOn(navigator.clipboard, 'writeText').and.rejectWith(new Error('blocked'));
    await fixture.componentInstance.copy();
    expect(write).toHaveBeenCalledWith('select count(*) as "row_count" from s.t where t.region = :p0\n');
    expect(toast.warning).toHaveBeenCalled();
  });

  it('shows why the query could not be compiled, and retries', async () => {
    const failure = new HttpErrorResponse({ status: 403, error: { title: 'Forbidden', detail: 'Only BI developers can view SQL' } });
    await open(throwError(() => failure));
    expect(el.textContent).toContain('Could not compile the query');
    expect(copyButton().disabled).toBeTrue();
    await fixture.componentInstance.copy();
    api.explain.and.returnValue(of(explained()));
    [...el.querySelectorAll<HTMLButtonElement>('button')].find((b) => b.textContent!.includes('Try again'))!.click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(api.explain).toHaveBeenCalledTimes(2);
    expect(el.querySelector('[data-test="explain-sql"]')).not.toBeNull();
    [...el.querySelectorAll<HTMLButtonElement>('button')].find((b) => b.textContent!.trim() === 'Close')!.click();
    expect(ref.close).toHaveBeenCalled();
  });
});
