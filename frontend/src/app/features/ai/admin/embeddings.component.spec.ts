import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';
import { EmbeddingApi } from '@core/api/ai-admin-api.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { EmbeddingsComponent } from './embeddings.component';
import { embeddingJob, hybridStatus, keywordOnlyStatus } from './testing/ai-admin-fixtures';

describe('EmbeddingsComponent', () => {
  let fixture: ComponentFixture<EmbeddingsComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<EmbeddingApi>;
  let dialogs: jasmine.SpyObj<DialogService>;
  let toast: jasmine.SpyObj<ToastService>;

  beforeEach(() => {
    api = jasmine.createSpyObj<EmbeddingApi>('EmbeddingApi', ['status', 'rebuild', 'jobs', 'job', 'cancel']);
    api.status.and.returnValue(of(keywordOnlyStatus()));
    api.jobs.and.returnValue(of([]));
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['confirm']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error', 'info']);
    TestBed.configureTestingModule({
      providers: [
        { provide: EmbeddingApi, useValue: api },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
      ],
    });
  });

  function render(): void {
    fixture = TestBed.createComponent(EmbeddingsComponent);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  function click(selector: string): void {
    q<HTMLButtonElement>(selector)!.click();
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
  }

  it('keyword-only with AI off: the reason in plain words, and rebuild is blocked', fakeAsync(() => {
    render();
    expect(q('[data-test="emb-mode"]')!.textContent).toContain('Keywords only');
    expect(q('[data-test="emb-reason"]')!.textContent).toContain('The AI model for metadata is off');
    expect(q('[data-test="emb-reason"]')!.textContent).toContain('The AI assistant is disabled.');
    expect(q('[data-test="emb-reason"]')!.classList).toContain('eb-banner--warning');
    expect(q('[data-test="emb-objects"]')!.textContent).toContain('0 of 4,264');
    expect(q('[data-test="emb-weights"]')).toBeNull();
    expect(q('[data-test="emb-blocked"]')).not.toBeNull();
    expect(q<HTMLButtonElement>('[data-test="emb-rebuild"]')!.disabled).toBeTrue();
    expect(q<HTMLButtonElement>('[data-test="emb-rebuild-full"]')!.disabled).toBeTrue();
    expect(el.textContent).toContain('No rebuilds yet');
  }));

  it('hybrid: model, dimensions, schemas, coverage and weights', fakeAsync(() => {
    api.status.and.returnValue(of(hybridStatus()));
    api.jobs.and.returnValue(of([embeddingJob(), embeddingJob({ id: 2, status: 'FAILED', lastError: 'Quota exceeded', fullRebuild: true, triggeredBy: null, model: null })]));
    render();
    expect(q('[data-test="emb-mode"]')!.textContent).toContain('Hybrid');
    expect(q('[data-test="emb-reason"]')).toBeNull();
    expect(el.textContent).toContain('text-embedding-3-small');
    expect(el.textContent).toContain('(configured 1024)');
    expect(el.textContent).toContain('sales, hr');
    expect(q('[data-test="emb-objects"]')!.textContent).toContain('Glossary terms');
    expect(q('[data-test="emb-weights"]')!.textContent).toContain('Glossary pin weight');
    expect(el.querySelectorAll('[data-test="emb-job-row"]').length).toBe(2);
    expect(q('[data-test="emb-jobs"]')!.textContent).toContain('Quota exceeded');
    expect(q<HTMLButtonElement>('[data-test="emb-rebuild"]')!.disabled).toBeFalse();
  }));

  it('not embedded yet: a soft note, and rebuild is possible', fakeAsync(() => {
    api.status.and.returnValue(of(hybridStatus({ retrievalMode: 'KEYWORD_ONLY', reason: 'NOT_EMBEDDED', message: null })));
    render();
    expect(q('[data-test="emb-reason"]')!.classList).not.toContain('eb-banner--warning');
    expect(q('[data-test="emb-blocked"]')).toBeNull();
  }));

  it('rebuilds the changes with live progress, then reloads and toasts', fakeAsync(() => {
    api.status.and.returnValue(of(hybridStatus()));
    const running = embeddingJob({ id: 4, status: 'RUNNING', processed: 30, finishedAt: null });
    api.rebuild.and.returnValue(of(running));
    api.job.and.returnValues(of(running), of(embeddingJob({ id: 4 })));
    render();
    click('[data-test="emb-rebuild"]');
    expect(api.rebuild).toHaveBeenCalledWith(false);
    expect(q('[data-test="emb-job"]')!.textContent).toContain('Rebuild of changes');
    expect(q('[data-test="emb-job"]')!.textContent).toContain('30 of 100');
    expect(q<HTMLButtonElement>('[data-test="emb-rebuild"]')!.disabled).toBeTrue();
    tick(2000);
    fixture.detectChanges();
    expect(q('[data-test="emb-job"]')).toBeNull();
    expect(api.status).toHaveBeenCalledTimes(2);
    expect(api.jobs).toHaveBeenCalledTimes(2);
    expect(toast.success).toHaveBeenCalledWith('40 embedded, 55 unchanged, 5 removed.', 'Embeddings rebuilt');
  }));

  it('a full rebuild asks first', fakeAsync(() => {
    api.status.and.returnValue(of(hybridStatus()));
    dialogs.confirm.and.resolveTo(false);
    render();
    click('[data-test="emb-rebuild-full"]');
    expect(dialogs.confirm).toHaveBeenCalled();
    expect(api.rebuild).not.toHaveBeenCalled();
    dialogs.confirm.and.resolveTo(true);
    api.rebuild.and.returnValue(of(embeddingJob({ status: 'FAILED', lastError: 'Model not found', fullRebuild: true })));
    click('[data-test="emb-rebuild-full"]');
    expect(api.rebuild).toHaveBeenCalledWith(true);
    expect(q('[data-test="emb-job-error"]')!.textContent).toContain('Model not found');
  }));

  it('explains a refused rebuild: AI off, or another error', fakeAsync(() => {
    api.status.and.returnValue(of(hybridStatus()));
    api.rebuild.and.returnValue(throwError(() => new ApiError(503, 'off')));
    render();
    click('[data-test="emb-rebuild"]');
    expect(q('[data-test="emb-rebuild-error"]')!.textContent).toContain('configure a provider and an embedding model first');
    api.rebuild.and.returnValue(throwError(() => new ApiError(409, 'A job is running.')));
    click('[data-test="emb-rebuild"]');
    expect(q('[data-test="emb-rebuild-error"]')!.textContent).toContain('A job is running.');
  }));

  it('follows a job that is already running and cancels it', fakeAsync(() => {
    const running = embeddingJob({ id: 9, status: 'RUNNING', fullRebuild: true, processed: 10, failed: 2, finishedAt: null });
    api.status.and.returnValue(of(hybridStatus({ lastJob: running })));
    api.job.and.returnValue(of(running));
    api.cancel.and.returnValue(of(undefined));
    render();
    tick(); // the first poll
    fixture.detectChanges();
    expect(q('[data-test="emb-job"]')!.textContent).toContain('Full rebuild');
    expect(q('[data-test="emb-job"]')!.textContent).toContain('2 failed');
    click('[data-test="emb-cancel"]');
    expect(api.cancel).toHaveBeenCalledWith(9, { silent: true });
    expect(toast.info).toHaveBeenCalled();
    expect(q('[data-test="emb-cancel"]')!.textContent).toContain('Stopping');
    expect(q<HTMLButtonElement>('[data-test="emb-cancel"]')!.disabled).toBeTrue();
    fixture.destroy();
    discardPeriodicTasks();
  }));

  it('a failed cancel says so', fakeAsync(() => {
    const running = embeddingJob({ id: 9, status: 'RUNNING', finishedAt: null });
    api.status.and.returnValue(of(hybridStatus({ lastJob: running })));
    api.job.and.returnValue(of(running));
    api.cancel.and.returnValue(throwError(() => new ApiError(404, 'Gone')));
    render();
    click('[data-test="emb-cancel"]');
    expect(toast.error).toHaveBeenCalledWith('Gone', 'Could not cancel');
    fixture.destroy();
    discardPeriodicTasks();
  }));

  it('shows load errors', fakeAsync(() => {
    api.status.and.returnValue(throwError(() => new ApiError(500, 'x')));
    api.jobs.and.returnValue(throwError(() => new ApiError(500, 'x')));
    render();
    expect(el.textContent).toContain('Could not load the embedding status');
    expect(el.textContent).toContain('Could not load the jobs');
  }));
});
