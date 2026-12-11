import { fakeAsync, tick } from '@angular/core/testing';
import { ImportRun } from '@core/api/connection-models';
import { ApiError } from '@core/http/api-error';
import { Observable, of } from 'rxjs';
import { importRun, preview } from '../testing/connection-fixtures';
import { columnErrors, columnRequests, editsFrom, isLegacyExcel, percent, pollRun, tableNameError, uploadErrorMessage } from './import-state';
import { describeRefresh, normalizeSchedule, scheduleError } from './schedule-editor.component';

describe('import state', () => {
  const columns = preview().columns;

  it('edits start from the inferred columns and keep earlier edits on a new preview', () => {
    const edits = editsFrom(columns);
    expect(edits[2]).toEqual({ sourceName: 'Booked on', name: 'booked_on', type: 'DATE', format: 'dd.MM.yyyy', skip: false });
    const changed = edits.map((e) => (e.sourceName === 'Region' ? { ...e, name: 'area' } : e));
    expect(editsFrom(columns, changed)[0].name).toBe('area');
  });

  it('sends only real overrides; skipped columns as skip only', () => {
    const edits = editsFrom(columns).map((e) =>
      e.sourceName === 'Region' ? { ...e, name: ' area ' } : e.sourceName === 'Amount' ? { ...e, skip: true, name: 'x' } : { ...e, type: 'TIMESTAMP' as const, format: '' },
    );
    expect(columnRequests(columns, edits)).toEqual([
      { sourceName: 'Region', name: 'area' },
      { sourceName: 'Amount', skip: true },
      { sourceName: 'Booked on', type: 'TIMESTAMP', format: null },
    ]);
    expect(columnRequests(columns, editsFrom(columns))).toEqual([]);
    expect(columnRequests(columns, [{ sourceName: 'gone', name: 'g', type: 'TEXT', format: '', skip: false }])).toEqual([]);
  });

  it('checks column names, duplicates and that something is left', () => {
    const edits = editsFrom(columns);
    expect(columnErrors(edits)).toEqual({ byColumn: {}, general: null });
    const bad = edits.map((e, i) => (i === 0 ? { ...e, name: 'Bad Name' } : i === 1 ? { ...e, name: 'booked_on' } : e));
    const result = columnErrors(bad);
    expect(result.byColumn['Region']).toContain('e.g. bad_name');
    expect(result.byColumn['Amount']).toBe('Another column has this name.');
    expect(result.byColumn['Booked on']).toBe('Another column has this name.');
    expect(columnErrors(edits.map((e) => ({ ...e, skip: true }))).general).toBe('Keep at least one column.');
    expect(columnErrors([{ ...edits[0], name: '' }]).byColumn['Region']).toContain('starting with a letter');
  });

  it('validates table names', () => {
    expect(tableNameError('')).toBe('Give the table a name.');
    expect(tableNameError('Sales')).toContain('lower-case');
    expect(tableNameError('sales_2024')).toBeNull();
  });

  it('explains upload failures in plain words', () => {
    expect(uploadErrorMessage(new ApiError(413, 'too large'), 'big.csv')).toContain('larger than the upload limit');
    expect(uploadErrorMessage(new ApiError(400, 'Save it as .xlsx'), 'old.xls')).toContain('Excel 97–2003');
    expect(uploadErrorMessage(new ApiError(400, 'Only .xlsx files; .xls is not supported'), 'renamed.bin')).toContain('save it as .xlsx');
    expect(uploadErrorMessage(new ApiError(0, 'x'), 'a.csv')).toContain('interrupted');
    expect(uploadErrorMessage(new ApiError(400, 'The file is empty'), 'a.csv')).toBe('The file is empty');
    expect(isLegacyExcel('A.XLS ')).toBeTrue();
    expect(isLegacyExcel('a.xlsx')).toBeFalse();
    expect(percent(5, 10)).toBe(50);
    expect(percent(5, null)).toBeNull();
    expect(percent(20, 10)).toBe(100);
  });

  it('polls a run until it is no longer RUNNING', fakeAsync(() => {
    const answers: ImportRun[] = [importRun(), importRun(), importRun({ status: 'SUCCEEDED', rowsLoaded: 3 })];
    let calls = 0;
    const seen: string[] = [];
    let completed = false;
    pollRun((): Observable<ImportRun> => of(answers[calls++]), 100).subscribe({ next: (r) => seen.push(r.status), complete: () => (completed = true) });
    tick(300);
    expect(seen).toEqual(['RUNNING', 'RUNNING', 'SUCCEEDED']);
    expect(completed).toBeTrue();
    expect(calls).toBe(3);
  }));

  it('schedules: normalized for the API, checked and described', () => {
    expect(normalizeSchedule({ frequency: 'MANUAL', time: '07:00', day: 'MONDAY' })).toEqual({ frequency: 'MANUAL', time: null, day: null });
    expect(normalizeSchedule({ frequency: 'HOURLY', time: '09:15', day: null })).toEqual({ frequency: 'HOURLY', time: '00:15', day: null });
    expect(normalizeSchedule({ frequency: 'WEEKLY', time: 'bad', day: null })).toEqual({ frequency: 'WEEKLY', time: '06:00', day: 'MONDAY' });
    expect(normalizeSchedule({ frequency: 'DAILY', time: '23:59', day: 'FRIDAY' })).toEqual({ frequency: 'DAILY', time: '23:59', day: null });
    expect(scheduleError({ frequency: 'DAILY', time: '25:00', day: null })).toContain('HH:mm');
    expect(scheduleError({ frequency: 'MANUAL', time: null, day: null })).toBeNull();
    expect(describeRefresh(null)).toBe('Manual refresh only');
    expect(describeRefresh({ frequency: 'HOURLY', time: '00:15', day: null })).toBe('Every hour at :15');
    expect(describeRefresh({ frequency: 'WEEKLY', time: '07:30', day: 'TUESDAY' })).toBe('Every Tuesday at 07:30');
    expect(describeRefresh({ frequency: 'DAILY', time: null, day: null })).toBe('Every day at 00:00');
  });
});
