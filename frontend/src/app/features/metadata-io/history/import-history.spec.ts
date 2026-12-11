import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { MetadataIoApi } from '@core/api/metadata-io-api.service';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { countsOf, job, page, planRow, summary } from '../testing/metadata-fixtures';
import { ImportHistoryComponent } from './import-history.component';
import { ImportJobComponent, optionsText } from './import-job.component';

describe('Import history', () => {
  let api: jasmine.SpyObj<MetadataIoApi>;
  let navigate: jasmine.Spy;

  beforeEach(() => {
    api = jasmine.createSpyObj<MetadataIoApi>('MetadataIoApi', ['imports', 'importJob']);
  });

  function setup(): void {
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: MetadataIoApi, useValue: api }] });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
  }

  describe('ImportHistoryComponent', () => {
    let fixture: ComponentFixture<ImportHistoryComponent>;
    let el: HTMLElement;

    function render(inputs: Record<string, unknown> = {}): void {
      setup();
      fixture = TestBed.createComponent(ImportHistoryComponent);
      for (const [k, v] of Object.entries(inputs)) fixture.componentRef.setInput(k, v);
      fixture.detectChanges();
      flush();
      fixture.detectChanges();
      el = fixture.nativeElement;
    }
    const rows = () => Array.from(el.querySelectorAll<HTMLTableRowElement>('[data-test="history-row"]'));

    it('lists jobs newest first with what, file, mode, status and rows', fakeAsync(() => {
      api.imports.and.returnValue(
        of(page([summary({ mode: 'APPLY', applied: true }), summary({ id: 11, artifact: 'BUNDLE', status: 'FAILED', error: 'The file could not be read', counts: countsOf([]), fileName: null })], 2)),
      );
      render();
      expect(api.imports).toHaveBeenCalledWith({ artifact: null, page: 0, size: 20 });
      const [applied, failed] = rows().map((r) => Array.from(r.cells).map((c) => c.textContent!.trim()));
      expect(applied[1]).toBe('Glossary');
      expect(applied[2]).toContain('glossary.csv');
      expect(applied[3]).toBe('Apply');
      expect(applied[4]).toContain('Succeeded');
      expect(applied[4]).toContain('Applied');
      expect(applied[5]).toBe('1 to create, 1 to update');
      expect(applied[6]).toBe('bi.admin');
      expect(rows()[0].querySelector('a')!.getAttribute('href')).toBe('/12');
      expect(failed[1]).toBe('Environment bundle');
      expect(failed[2]).toContain('—');
      expect(failed[3]).toBe('Dry run');
      expect(failed[4]).toContain('Failed');
      expect(failed[5]).toBe('The file could not be read');
      expect(el.querySelector('[role="status"]')!.textContent).toContain('1–2 of 2 imports');
    }));

    it('filters by artifact and pages through the URL', fakeAsync(() => {
      api.imports.and.returnValue(of(page([summary()], 45, 1)));
      render({ artifact: 'CATALOG', page: '1' });
      expect(api.imports).toHaveBeenCalledWith({ artifact: 'CATALOG', page: 1, size: 20 });
      const select = el.querySelector<HTMLSelectElement>('#history-artifact')!;
      expect(select.value).toBe('CATALOG');
      select.value = 'GLOSSARY';
      select.dispatchEvent(new Event('change'));
      expect(navigate.calls.mostRecent().args[1].queryParams).toEqual({ artifact: 'GLOSSARY', page: null });
      select.value = '';
      select.dispatchEvent(new Event('change'));
      expect(navigate.calls.mostRecent().args[1].queryParams).toEqual({ artifact: null, page: null });
      el.querySelector<HTMLButtonElement>('[data-test="history-next"]')!.click();
      expect(navigate.calls.mostRecent().args[1].queryParams).toEqual({ page: 2 });
      el.querySelector<HTMLButtonElement>('[data-test="history-prev"]')!.click();
      expect(navigate.calls.mostRecent().args[1].queryParams).toEqual({ page: null });
    }));

    it('reads a bad page number as the first page', fakeAsync(() => {
      api.imports.and.returnValue(of(page([summary()])));
      render({ page: 'x', artifact: 'nonsense' });
      expect(api.imports).toHaveBeenCalledWith({ artifact: null, page: 0, size: 20 });
    }));

    it('shows empty and error states', fakeAsync(() => {
      api.imports.and.returnValue(of(page([])));
      render({ artifact: 'RELATIONSHIPS' });
      expect(el.textContent).toContain('No relationships imports so far.');
      TestBed.resetTestingModule();
      render();
      expect(el.textContent).toContain('Dry runs and applied imports show up here.');
      TestBed.resetTestingModule();
      api.imports.and.returnValue(throwError(() => new ApiError(500, 'Down')));
      render();
      expect(el.textContent).toContain('Could not load the import history');
    }));
  });

  describe('ImportJobComponent', () => {
    let fixture: ComponentFixture<ImportJobComponent>;
    let el: HTMLElement;
    let crumbs: jasmine.Spy;

    function render(id = '12'): void {
      setup();
      crumbs = spyOn(TestBed.inject(BreadcrumbService), 'set');
      fixture = TestBed.createComponent(ImportJobComponent);
      fixture.componentRef.setInput('id', id);
      fixture.detectChanges();
      flush();
      fixture.detectChanges();
      el = fixture.nativeElement;
    }

    it('shows the job, its options and the stored plan', fakeAsync(() => {
      const plan = [planRow(), planRow({ row: 2, action: 'ERROR', reason: 'Unknown domain' })];
      api.importJob.and.returnValue(of(job({ mode: 'APPLY', status: 'FAILED', error: '1 row(s) have conflicts or errors', plan, counts: countsOf(plan) })));
      render();
      expect(api.importJob).toHaveBeenCalledWith(12);
      expect(el.querySelector('#job-title')!.textContent).toContain('Glossary · Apply');
      expect(el.querySelector('[data-test="job-error"]')!.textContent).toContain('1 row(s) have conflicts');
      expect(el.textContent).toContain('Approve on import: no · Skip rows with errors: no');
      expect(el.textContent).toContain('abc123');
      expect(el.querySelectorAll('[data-test="plan-row"]')[0].getAttribute('data-action')).toBe('ERROR');
      expect(crumbs.calls.mostRecent().args[0][2]).toEqual({ label: 'glossary.csv (#12)', url: null });
    }));

    it('says when nothing changed and when the job was applied', fakeAsync(() => {
      const plan = [planRow({ action: 'UNCHANGED' })];
      api.importJob.and.returnValue(of(job({ mode: 'APPLY', applied: true, plan, counts: countsOf(plan), fileSha256: null })));
      render();
      expect(el.querySelector('[data-test="job-applied"]')).not.toBeNull();
      expect(el.textContent).toContain('Nothing to change');
    }));

    it('shows not found and other errors', fakeAsync(() => {
      api.importJob.and.returnValue(throwError(() => new ApiError(404, 'Import not found')));
      render();
      expect(el.textContent).toContain('Import not found');
      expect(crumbs.calls.mostRecent().args[0][2].label).toBe('Import');
      TestBed.resetTestingModule();
      api.importJob.and.returnValue(throwError(() => new ApiError(500, 'Down')));
      render();
      expect(el.textContent).toContain('Could not load this import');
    }));

    it('writes options as a sentence', () => {
      expect(optionsText(null)).toBe('—');
      expect(optionsText({ includeMembers: true, other: 3 })).toBe('Members: yes · other: 3');
    });
  });
});
