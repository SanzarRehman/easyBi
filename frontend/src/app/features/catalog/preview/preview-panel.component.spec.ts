import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { CatalogApi } from '@core/api/catalog-api.service';
import { Preview } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { Observable, of, throwError } from 'rxjs';
import { PreviewPanelComponent } from './preview-panel.component';

@Component({
  imports: [PreviewPanelComponent],
  template: `<eb-preview-panel [tableId]="id()" />`,
})
class HostComponent {
  id = signal(21);
}

const base: Preview = {
  tableId: 21,
  schema: 'sales',
  table: 'orders',
  columns: [
    { name: 'id', dataType: 'integer', masked: false },
    { name: 'card', dataType: 'text', masked: true },
    { name: 'active', dataType: 'boolean', masked: false },
  ],
  hiddenColumns: [],
  rowFilters: [],
  noRows: false,
  noRowsReason: null,
  rows: [
    [1, '••••1234', true],
    [2, null, false],
  ],
  rowLimit: 50,
  elapsedMillis: 12,
};

describe('PreviewPanelComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let response: Observable<Preview>;
  let api: jasmine.SpyObj<CatalogApi>;

  async function render(preview: Partial<Preview> | Error): Promise<HTMLElement> {
    response = preview instanceof Error ? throwError(() => preview) : of({ ...base, ...preview });
    fixture = TestBed.createComponent(HostComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  beforeEach(() => {
    api = jasmine.createSpyObj<CatalogApi>('CatalogApi', ['preview']);
    api.preview.and.callFake(() => response);
    TestBed.configureTestingModule({ providers: [{ provide: CatalogApi, useValue: api }] });
  });

  it('shows the rows, marks masked columns and nulls, right-aligns numbers', async () => {
    const el = await render({});
    expect(api.preview).toHaveBeenCalledWith(21, 50);
    const headers = Array.from(el.querySelectorAll('thead th')).map((th) => th.textContent!.trim());
    expect(headers[2]).toContain('card');
    expect(el.querySelector('th.masked')!.textContent).toContain('card');
    expect(el.querySelector('th.masked eb-icon')).not.toBeNull();
    expect(el.querySelectorAll('tbody tr').length).toBe(2);
    expect(el.querySelector('td.is-null')!.textContent!.trim()).toBe('null');
    expect(el.querySelector('tbody td.is-num:nth-child(2)')!.textContent!.trim()).toBe('1');
    expect(el.textContent).toContain('2 rows shown (limit 50)');
    expect(el.querySelector('[data-test="column-policy-banner"]')!.textContent).toContain('1 masked column');
    expect(el.querySelector('[data-test="row-filter-banner"]')).toBeNull();
  });

  it('explains applied row filters with the number of allowed values', async () => {
    const el = await render({ rowFilters: [{ column: 'branch_code', attribute: 'branch', allowedValues: 2 }] });
    const banner = el.querySelector('[data-test="row-filter-banner"]')!;
    expect(banner.textContent).toContain('branch_code');
    expect(banner.textContent).toContain('branch');
    expect(banner.textContent).toContain('2 allowed values');
  });

  it('lists hidden columns', async () => {
    const el = await render({ hiddenColumns: ['salary', 'ssn'], columns: base.columns.map((c) => ({ ...c, masked: false })) });
    const banner = el.querySelector('[data-test="column-policy-banner"]')!;
    expect(banner.textContent).toContain('2 hidden columns');
    expect(banner.textContent).toContain('salary');
    expect(banner.textContent).toContain('ssn');
  });

  it('shows the no-rows reason and no table', async () => {
    const el = await render({ noRows: true, noRowsReason: "You have no 'region' value, which this table requires", rows: [] });
    expect(el.querySelector('[data-test="no-rows-banner"]')!.textContent).toContain("no 'region' value");
    expect(el.querySelector('table')).toBeNull();
  });

  it('says when a filtered table has no matching rows', async () => {
    const el = await render({ rows: [], rowFilters: [{ column: 'b', attribute: 'branch', allowedValues: 1 }] });
    expect(el.textContent).toContain('none of its rows match your access filters');
  });

  it('shows the server message when the preview fails', async () => {
    const el = await render(new ApiError(502, 'The source database could not run the preview'));
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('could not run the preview');
  });

  it('reloads with another row limit', async () => {
    const el = await render({});
    const select = el.querySelector('#preview-rows') as HTMLSelectElement;
    select.value = '200';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(api.preview).toHaveBeenCalledWith(21, 200);
  });
});
