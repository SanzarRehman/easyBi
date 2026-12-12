import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { MetadataIoApi } from '@core/api/metadata-io-api.service';
import { ImportEvent, ImportOptions, MetadataArtifact } from '@core/api/metadata-io-models';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { Subject, of, throwError } from 'rxjs';
import { countsOf, csvFile, fakeAuth, job, planRow } from '../testing/metadata-fixtures';
import { ImportWizardComponent } from './import-wizard.component';

describe('ImportWizardComponent', () => {
  let fixture: ComponentFixture<ImportWizardComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<MetadataIoApi>;
  let calls: { artifact: MetadataArtifact; file: File; options: ImportOptions; events: Subject<ImportEvent> }[];

  beforeEach(() => {
    calls = [];
    api = jasmine.createSpyObj<MetadataIoApi>('MetadataIoApi', ['import', 'limits']);
    api.limits.and.returnValue(throwError(() => new ApiError(403, 'Forbidden')));
    api.import.and.callFake((artifact, file, options) => {
      const events = new Subject<ImportEvent>();
      calls.push({ artifact, file, options, events });
      return events;
    });
  });

  function render(roles: Role[], artifact: string | null = null): void {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: MetadataIoApi, useValue: api }, { provide: AuthService, useValue: fakeAuth(roles) }],
    });
    fixture = TestBed.createComponent(ImportWizardComponent);
    fixture.componentRef.setInput('artifact', artifact);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const q = (test: string) => el.querySelector<HTMLElement>(`[data-test="${test}"]`);
  const button = (test: string) => q(test) as HTMLButtonElement;
  function pickFile(file = csvFile()): void {
    const input = q('import-file-input') as HTMLInputElement;
    Object.defineProperty(input, 'files', { value: [file], configurable: true });
    input.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }
  function answer(result: ReturnType<typeof job> | ApiError): void {
    const call = calls[calls.length - 1];
    if (result instanceof ApiError) call.events.error(result);
    else call.events.next({ kind: 'done', job: result });
    fixture.detectChanges();
  }
  function click(test: string): void {
    button(test).click();
    fixture.detectChanges();
  }

  it('offers stewards every artifact but the bundle, and platform admins all of them', () => {
    render(['DATA_STEWARD']);
    expect(Array.from(el.querySelectorAll('[data-test^="artifact-"]')).map((a) => a.getAttribute('data-test'))).toEqual([
      'artifact-GLOSSARY',
      'artifact-CATALOG',
      'artifact-RELATIONSHIPS',
      'artifact-KNOWLEDGE',
    ]);
    expect(q('dropzone')).toBeNull();
    TestBed.resetTestingModule();
    render(['PLATFORM_ADMIN']);
    expect(q('artifact-BUNDLE')).not.toBeNull();
  });

  it('preselects ?artifact= only when the user may import it', () => {
    render(['DATA_ADMIN'], 'BUNDLE');
    expect(fixture.componentInstance.state().artifact).toBeNull();
    TestBed.resetTestingModule();
    render(['DATA_ADMIN'], 'RELATIONSHIPS');
    expect(fixture.componentInstance.state().artifact).toBe('RELATIONSHIPS');
    expect(q('dropzone')!.textContent).toContain('CSV · up to 20 MB and 10,000 rows');
    expect(q('import-file-input')!.getAttribute('accept')).toBe('.csv');
  });

  it('shows the configured limits when the server sends them', () => {
    api.limits.and.returnValue(of({ maxImportMb: 5, maxImportRows: 2500, maxExportRows: 100000 }));
    render(['DATA_STEWARD'], 'GLOSSARY');
    expect(q('dropzone')!.textContent).toContain('up to 5 MB and 2,500 rows');
    pickFile();
    fixture.componentInstance.dryRun();
    calls[0].events.error(new ApiError(413, 'The request is too large.'));
    fixture.detectChanges();
    expect(el.textContent).toContain('larger than the import limit (5 MB).');
  });

  it('shows the options of the artifact', () => {
    render(['PLATFORM_ADMIN'], 'GLOSSARY');
    pickFile();
    expect(q('opt-asApproved')).not.toBeNull();
    expect(q('opt-includeMembers')).toBeNull();
    (el.querySelector('[data-test="artifact-BUNDLE"] input') as HTMLInputElement).dispatchEvent(new Event('change'));
    fixture.detectChanges();
    pickFile(csvFile('bundle.json', '{}'));
    expect(q('opt-includeMembers')).not.toBeNull();
    (el.querySelector('[data-test="artifact-CATALOG"] input') as HTMLInputElement).dispatchEvent(new Event('change'));
    fixture.detectChanges();
    pickFile(csvFile('catalog.xlsx'));
    expect(q('opt-asApproved')).toBeNull();
    expect(q('opt-skipErrors')).not.toBeNull();
    expect(q('opt-connection')).toBeNull();
  });

  it('dry runs a knowledge pack against another connection when one is named', () => {
    render(['DATA_STEWARD'], 'KNOWLEDGE');
    pickFile(csvFile('pack.json', '{}'));
    expect(q('opt-asApproved')).toBeNull();
    const target = q('opt-connection') as HTMLInputElement;
    target.value = '  copy_db ';
    target.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    click('dry-run');
    expect(calls[0].artifact).toBe('KNOWLEDGE');
    expect(calls[0].options).toEqual(jasmine.objectContaining({ mode: 'DRY_RUN', connection: 'copy_db' }));
  });

  it('refuses a file of the wrong kind before uploading', () => {
    render(['DATA_STEWARD'], 'RELATIONSHIPS');
    pickFile(csvFile('relationships.xlsx'));
    expect(q('file-error')!.textContent).toContain('take CSV');
    expect(q('dry-run')).toBeNull();
    expect(api.import).not.toHaveBeenCalled();
  });

  it('dry runs with progress, reviews the plan with errors first and applies', fakeAsync(() => {
    render(['DATA_STEWARD'], 'GLOSSARY');
    const dropped = csvFile('dropped.csv');
    const drop = new Event('drop') as DragEvent;
    Object.defineProperty(drop, 'dataTransfer', { value: { files: [dropped] } });
    q('dropzone')!.dispatchEvent(new Event('dragover'));
    q('dropzone')!.dispatchEvent(drop);
    fixture.detectChanges();
    expect(q('import-file')!.textContent).toContain('dropped.csv');
    click('opt-asApproved');
    click('dry-run');
    expect(calls[0].options).toEqual({ mode: 'DRY_RUN', asApproved: true, includeMembers: false, skipErrors: false, connection: '' });
    expect(calls[0].file).toBe(dropped);
    calls[0].events.next({ kind: 'progress', loaded: 1, total: 4 });
    calls[0].events.next({ kind: 'progress', loaded: 1, total: null });
    fixture.detectChanges();
    expect(el.querySelector('[role="progressbar"]')!.getAttribute('aria-valuenow')).toBe('25');
    expect(button('dry-run').disabled).toBeTrue();

    const rows = [planRow({ row: 1 }), planRow({ row: 2, action: 'UPDATE', changes: ['definition', 'synonyms'] }), planRow({ row: 3, action: 'UNCHANGED' })];
    answer(job({ plan: rows, counts: countsOf(rows) }));
    flush();
    expect(q('plan-summary')!.textContent).toContain('1 to create, 1 to update, 1 unchanged');
    expect(q('count-CREATE')!.textContent).toContain('1');
    expect(button('count-CONFLICT').disabled).toBeTrue();
    expect(el.querySelectorAll('[data-test="plan-row"]').length).toBe(3);
    expect(document.activeElement?.id).toBe('import-review-heading');

    click('apply');
    expect(calls[1].options.mode).toBe('APPLY');
    answer(job({ mode: 'APPLY', applied: true, id: 13, plan: rows, counts: countsOf(rows) }));
    flush();
    expect(q('result-applied')!.textContent).toContain('1 created, 1 updated, 1 unchanged');
    expect(q('result-history')!.getAttribute('href')).toBe('/history/13');
    expect(q('plan')).toBeNull();
  }));

  it('shows "Nothing to change" when every row is unchanged, with Apply disabled', fakeAsync(() => {
    render(['DATA_STEWARD'], 'GLOSSARY');
    pickFile();
    click('dry-run');
    const rows = [planRow({ action: 'UNCHANGED' }), planRow({ row: 2, action: 'UNCHANGED' })];
    answer(job({ plan: rows, counts: countsOf(rows) }));
    flush();
    expect(q('nothing-to-change')!.textContent).toContain('All 2 rows match');
    expect(button('apply').disabled).toBeTrue();
    expect(el.querySelector('#apply-hint')!.textContent).toContain('Nothing to change');
  }));

  it('keeps Apply disabled while rows conflict, unless they are skipped', fakeAsync(() => {
    render(['DATA_STEWARD'], 'GLOSSARY');
    pickFile();
    click('dry-run');
    const rows = [planRow(), planRow({ row: 2, action: 'CONFLICT', reason: 'Deprecated term' }), planRow({ row: 3, action: 'ERROR', reason: 'Unknown domain' })];
    answer(job({ plan: rows, counts: countsOf(rows) }));
    flush();
    expect(q('plan-blocking')!.textContent).toContain('2 rows have a conflict or error');
    expect(Array.from(el.querySelectorAll('[data-test="plan-row"]')).map((r) => r.getAttribute('data-action'))).toEqual(['ERROR', 'CONFLICT', 'CREATE']);
    expect(button('apply').disabled).toBeTrue();
    click('opt-skipErrors');
    expect(q('plan')).not.toBeNull();
    expect(q('plan-blocking')!.textContent).toContain('will be skipped');
    expect(button('apply').disabled).toBeFalse();
    click('apply');
    expect(calls[1].options).toEqual(jasmine.objectContaining({ mode: 'APPLY', skipErrors: true }));
    answer(job({ mode: 'APPLY', applied: false, status: 'FAILED', error: 'The state changed', plan: rows, counts: countsOf(rows) }));
    flush();
    expect(q('result-failed')!.textContent).toContain('The state changed');
  }));

  it('dry runs the same file again or starts over with another one after a result', fakeAsync(() => {
    render(['DATA_STEWARD'], 'GLOSSARY');
    pickFile();
    click('dry-run');
    answer(job());
    click('apply');
    answer(job({ mode: 'APPLY', applied: true }));
    flush();
    click('dry-run-again');
    expect(calls.length).toBe(3);
    expect(calls[2].options.mode).toBe('DRY_RUN');
    const same = [planRow({ action: 'UNCHANGED' })];
    answer(job({ plan: same, counts: countsOf(same) }));
    flush();
    expect(q('nothing-to-change')).not.toBeNull();
    click('apply');
    expect(calls.length).toBe(3);

    answer(job());
    click('apply');
    answer(job({ mode: 'APPLY', applied: true }));
    click('import-another');
    flush();
    expect(q('dropzone')).not.toBeNull();
    expect(fixture.componentInstance.state().artifact).toBe('GLOSSARY');
  }));

  for (const [status, detail, expected] of [
    [400, 'Sheet Terms: column key is missing', 'Sheet Terms: column key is missing'],
    [403, null, 'You do not have permission to import glossary'],
    [413, null, 'larger than the import limit'],
  ] as const) {
    it(`shows a ${status} answer next to the dry run`, () => {
      render(['DATA_STEWARD'], 'GLOSSARY');
      pickFile();
      click('dry-run');
      answer(new ApiError(status, detail ?? 'x', detail ? { detail } : null));
      expect(q('import-error')!.textContent).toContain(expected);
      expect(button('dry-run').disabled).toBeFalse();
    });
  }

  it('cancels the request when the file changes', () => {
    render(['DATA_STEWARD'], 'GLOSSARY');
    pickFile();
    click('dry-run');
    expect(calls[0].events.observed).toBeTrue();
    fixture.componentInstance.clearFile();
    expect(calls[0].events.observed).toBeFalse();
    expect(fixture.componentInstance.state().running).toBeNull();
  });
});
