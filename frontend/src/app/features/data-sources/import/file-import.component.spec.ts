import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { UploadEvent } from '@core/api/connection-models';
import { ApiError } from '@core/http/api-error';
import { SchemaCache } from '@features/catalog/schema-cache.service';
import { Subject, of, throwError } from 'rxjs';
import { TYPES, connectorType, csvConnection, importRun, importedTable, preview, uploadView, EXCEL_TABLE_FIELDS } from '../testing/connection-fixtures';
import { FileImportComponent } from './file-import.component';

describe('FileImportComponent', () => {
  let fixture: ComponentFixture<FileImportComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConnectionApi>;
  let uploads: Subject<UploadEvent>;
  let cache: { invalidate: jasmine.Spy };

  function setup(connection = csvConnection()): void {
    uploads = new Subject<UploadEvent>();
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['get', 'types', 'upload', 'filePreview', 'fileImport', 'run', 'table']);
    api.get.and.returnValue(of(connection));
    api.types.and.returnValue(of([...TYPES, connectorType({ type: 'EXCEL2', category: 'FILE', capabilities: ['IMPORT'], tableFields: EXCEL_TABLE_FIELDS })]));
    api.upload.and.returnValue(uploads);
    api.filePreview.and.returnValue(of(preview({ detected: { delimiter: ',' } })));
    api.fileImport.and.returnValue(of(importRun()));
    api.run.and.returnValue(of(importRun({ status: 'SUCCEEDED', rowsLoaded: 1200, millis: 2300 })));
    api.table.and.returnValue(of(importedTable()));
    cache = { invalidate: jasmine.createSpy('invalidate') };
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: ConnectionApi, useValue: api }, { provide: SchemaCache, useValue: cache }],
    });
  }

  function render(inputs: Record<string, string> = {}): void {
    fixture = TestBed.createComponent(FileImportComponent);
    fixture.componentRef.setInput('id', '8');
    for (const [k, v] of Object.entries(inputs)) fixture.componentRef.setInput(k, v);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  const button = (text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim().startsWith(text))!;

  function pick(name: string): void {
    const input = q<HTMLInputElement>('[data-test="dropzone"] input[type="file"]')!;
    const data = new DataTransfer();
    data.items.add(new File(['Region;Amount'], name));
    input.files = data.files;
    input.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }

  function uploaded(view = uploadView()): void {
    uploads.next({ kind: 'progress', loaded: 40, total: 100 });
    fixture.detectChanges();
    uploads.next({ kind: 'done', upload: view });
    uploads.complete();
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
  }

  function type(selector: string, value: string, event = 'input'): void {
    const input = q<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event(event));
    fixture.detectChanges();
  }

  it('offers a drop zone limited to the type’s file extensions', fakeAsync(() => {
    setup();
    render({ wizard: '1' });
    expect(q('[aria-current="step"]')!.textContent).toContain('Load data');
    expect(q<HTMLInputElement>('[data-test="dropzone"] input')!.accept).toBe('.csv,.tsv,.txt');
    expect(q('h1')!.textContent).toContain('Upload a file');
  }));

  it('uploads with a progress bar, then shows the preview, columns and a suggested table name', fakeAsync(() => {
    setup();
    render();
    pick('Budget 2026.csv');
    expect(api.upload).toHaveBeenCalledWith(8, jasmine.any(File));
    uploads.next({ kind: 'progress', loaded: 40, total: 100 });
    fixture.detectChanges();
    expect(q('[role="progressbar"]')!.getAttribute('aria-valuenow')).toBe('40');
    expect(el.textContent).toContain('Uploading… 40%');
    uploaded();
    expect(q('[role="progressbar"]')).toBeNull();
    expect(el.querySelectorAll('eb-preview-table tbody tr').length).toBe(2);
    expect(el.querySelector('eb-preview-table td.null')!.textContent).toContain('∅');
    expect(el.querySelectorAll('eb-column-editor tbody tr').length).toBe(3);
    expect(q<HTMLInputElement>('#import-table')!.value).toBe('budget_2026');
    expect(el.textContent).toContain('Detected: delimiter “;”, encoding “UTF-8”');
    expect(document.activeElement).toBe(q('#import-preview-heading'));
  }));

  it('accepts a dropped file', fakeAsync(() => {
    setup();
    render();
    const zone = q('[data-test="dropzone"]')!;
    const over = new DragEvent('dragover', { dataTransfer: new DataTransfer() });
    zone.dispatchEvent(over);
    fixture.detectChanges();
    expect(zone.classList).toContain('over');
    const data = new DataTransfer();
    data.items.add(new File(['x'], 'drop.csv'));
    zone.dispatchEvent(new DragEvent('drop', { dataTransfer: data }));
    fixture.detectChanges();
    expect(api.upload).toHaveBeenCalled();
    button('Cancel').click();
    fixture.detectChanges();
    expect(q('[data-test="dropzone"]')).not.toBeNull();
  }));

  it('refuses .xls files before uploading, and explains a file that is too large', fakeAsync(() => {
    setup();
    render();
    pick('old.xls');
    expect(api.upload).not.toHaveBeenCalled();
    expect(q('[data-test="upload-error"]')!.textContent).toContain('save it as .xlsx');
    pick('huge.csv');
    uploads.error(new ApiError(413, 'Payload too large'));
    fixture.detectChanges();
    expect(q('[data-test="upload-error"]')!.textContent).toContain('larger than the upload limit');
    expect(q('[data-test="dropzone"]')).not.toBeNull();
  }));

  it('re-runs the preview when an option changes, and shows a preview that fails', fakeAsync(() => {
    setup();
    render();
    pick('a.csv');
    uploaded();
    type('#opt-delimiter', ';', 'change');
    tick(400);
    fixture.detectChanges();
    expect(api.filePreview).toHaveBeenCalledWith(8, 'up-1', { delimiter: ';', hasHeader: true, encoding: 'UTF-8' });
    expect(el.textContent).toContain('Detected: delimiter “,”');
    api.filePreview.and.returnValue(throwError(() => new ApiError(400, 'Row 3 has 5 values, expected 3')));
    type('#opt-encoding', 'windows-1252', 'change');
    tick(400);
    fixture.detectChanges();
    expect(q('[data-test="preview-error"]')!.textContent).toContain('Row 3 has 5 values');
  }));

  it('imports with column overrides and follows the run to its result', fakeAsync(() => {
    setup();
    render();
    pick('Budget 2026.csv');
    uploaded();
    type('#import-col-name-0', 'area');
    q<HTMLInputElement>('#import-col-keep-1')!.click();
    fixture.detectChanges();
    button('Import').click();
    fixture.detectChanges();
    expect(api.fileImport).toHaveBeenCalledWith(8, 'up-1', {
      tableName: 'budget_2026',
      options: { delimiter: 'auto', hasHeader: true, encoding: 'UTF-8' },
      columns: [
        { sourceName: 'Region', name: 'area' },
        { sourceName: 'Amount', skip: true },
      ],
    });
    expect(q('eb-run-progress [data-status="RUNNING"]')).not.toBeNull();
    tick(1500);
    fixture.detectChanges();
    const result = q('eb-run-progress')!;
    expect(result.textContent).toContain('Loaded 1,200 rows into “budget_2026”');
    expect(result.textContent).toContain('Took 2.3 s');
    expect(result.querySelector('a[href="/catalog/tables/501"]')).not.toBeNull();
    expect(cache.invalidate).toHaveBeenCalled();
    discardPeriodicTasks();
  }));

  it('a failed run offers to change settings and try again', fakeAsync(() => {
    setup();
    render();
    pick('a.csv');
    uploaded();
    api.fileImport.and.returnValue(of(importRun({ status: 'FAILED', error: 'Row 7: “abc” is not a number' })));
    button('Import').click();
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    expect(q('eb-run-progress [role="alert"]')!.textContent).toContain('is not a number');
    button('Change settings and try again').click();
    fixture.detectChanges();
    expect(q('[data-test="start-import"]')).not.toBeNull();
  }));

  it('checks the table and column names before importing, and explains an expired upload', fakeAsync(() => {
    setup();
    render();
    pick('a.csv');
    uploaded();
    type('#import-table', 'Bad name');
    type('#import-col-name-0', 'Region!');
    button('Import').click();
    fixture.detectChanges();
    flush();
    expect(api.fileImport).not.toHaveBeenCalled();
    expect(el.textContent).toContain('Use lower-case letters');
    expect(q('#import-col-err-0')).not.toBeNull();
    type('#import-table', 'ok_name');
    type('#import-col-name-0', 'region');
    api.fileImport.and.returnValue(throwError(() => new ApiError(404, 'Upload not found')));
    button('Import').click();
    fixture.detectChanges();
    expect(el.textContent).toContain('uploads expire');
  }));

  it('Excel: picks a sheet, and a new version keeps the table name', fakeAsync(() => {
    setup(csvConnection({ type: 'EXCEL2' }));
    render({ table: 'budget_2026' });
    expect(q('h1')!.textContent).toContain('Upload a new version of “budget_2026”');
    pick('Book.xlsx');
    uploaded(uploadView({ fileName: 'Book.xlsx', sheets: ['Summary', 'Data'], preview: null, previewError: 'The first sheet is empty' }));
    expect(q('[data-test="preview-error"]')!.textContent).toContain('The first sheet is empty');
    expect(q('#opt-sheet')).toBeNull();
    expect(Array.from(q<HTMLSelectElement>('#import-sheet')!.options).map((o) => o.value)).toEqual(['Summary', 'Data']);
    expect(q<HTMLInputElement>('#import-table')!.value).toBe('budget_2026');
    type('#import-sheet', 'Data', 'change');
    tick(400);
    expect(api.filePreview).toHaveBeenCalledWith(8, 'up-1', { sheet: 'Data', hasHeader: true });
    button('Choose another file').click();
    fixture.detectChanges();
    expect(q('[data-test="dropzone"]')).not.toBeNull();
  }));
});
