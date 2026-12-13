import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { TestBed } from '@angular/core/testing';
import { QueryResult } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { DETAIL_ROWS, DetailsDialogComponent, DetailsDialogData } from './details-dialog.component';
import { PointsDialogComponent, PointsDialogData } from './points-dialog.component';

const RESULT: QueryResult = {
  datasetId: 1,
  columns: [
    { name: 'state', label: 'State', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: 'state', aggregation: null, timeGrain: null },
    { name: 'ssn', label: 'SSN', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: true, field: 'ssn', aggregation: null, timeGrain: null },
  ],
  rows: [['TX', '•••1234']],
  rowCount: 1,
  truncated: true,
  warnings: ['Joined rows repeat'],
  appliedSecurity: { rowFilters: [{ table: 't', column: 'region', attribute: 'region', allowedValues: ['N'], allowedValueCount: 1 }], maskedFields: ['ssn'], noRows: false, noRowsReason: null },
  sql: null,
  elapsedMillis: 1,
  executedAt: '',
};

describe('interaction dialogs', () => {
  const ref = jasmine.createSpyObj<DialogRef<unknown>>('DialogRef', ['close']);

  it('lists the rows behind a point through the details endpoint, with notes', async () => {
    const api = jasmine.createSpyObj<ReportApi>('ReportApi', ['details']);
    api.details.and.returnValue(of(RESULT));
    const data: DetailsDialogData = {
      title: 'Sales by state',
      pointLabel: 'TX',
      reportId: 7,
      version: 'PUBLISHED',
      filters: [{ field: 'state', operator: 'IN', values: ['TX'] }],
    };
    TestBed.configureTestingModule({
      providers: [
        { provide: ReportApi, useValue: api },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: data },
      ],
    });
    const fixture = TestBed.createComponent(DetailsDialogComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(api.details).toHaveBeenCalledWith(7, { filters: data.filters, version: 'PUBLISHED', limit: DETAIL_ROWS });
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('h2')!.textContent).toContain('Details: TX');
    expect(el.querySelector('table')!.textContent).toContain('•••1234');
    const notes = el.querySelector('[data-test="details-notes"]')!.textContent!;
    expect(notes).toContain('Showing the first 1 rows; more rows exist.');
    expect(notes).toContain('Identical rows are shown once.');
    expect(notes).toContain('Row filters for your access are applied.');
    expect(notes).toContain('Masked fields show their masked values');
    expect(notes).toContain('Joined rows repeat');
    el.querySelector<HTMLButtonElement>('.eb-dialog__footer button')!.click();
    expect(ref.close).toHaveBeenCalled();
  });

  it('shows a details error with a retry', async () => {
    const api = jasmine.createSpyObj<ReportApi>('ReportApi', ['details']);
    api.details.and.returnValue(throwError(() => new ApiError(403, 'No access')));
    TestBed.configureTestingModule({
      providers: [
        { provide: ReportApi, useValue: api },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: { title: 'x', pointLabel: 'y', reportId: 1, version: 'LATEST', filters: [] } },
      ],
    });
    const fixture = TestBed.createComponent(DetailsDialogComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Could not load the details');
  });

  it('closes the data points table with the action chosen for a row', () => {
    const close = jasmine.createSpyObj<DialogRef<unknown>>('DialogRef', ['close']);
    const data: PointsDialogData = { title: 'Sales', result: RESULT, items: () => [{ id: 'details', label: 'Show details' }] };
    TestBed.configureTestingModule({
      providers: [
        { provide: DialogRef, useValue: close },
        { provide: DIALOG_DATA, useValue: data },
      ],
    });
    const fixture = TestBed.createComponent(PointsDialogComponent);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('h2')!.textContent).toContain('Data points: Sales');
    el.querySelector<HTMLButtonElement>('.cell-btn')!.click();
    fixture.detectChanges();
    el.querySelector<HTMLButtonElement>('[data-action="details"]')!.click();
    expect(close.close).toHaveBeenCalledWith(jasmine.objectContaining({ action: 'details' }));
    const choice = close.close.calls.mostRecent().args[0] as { point: { label: string } };
    expect(choice.point.label).toBe('TX · •••1234');
  });
});
