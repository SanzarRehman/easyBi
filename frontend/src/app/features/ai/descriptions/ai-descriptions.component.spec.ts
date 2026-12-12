import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { AiDescriptionsApi } from '@core/api/ai-descriptions-api.service';
import { CatalogApi } from '@core/api/catalog-api.service';
import { AiChannelStatus, AiFeature, DescriptionJob, Page, TableSummary } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { descriptionView, job } from '../testing/ai-fixtures';
import { AiDescriptionsComponent } from './ai-descriptions.component';
import { JOB_POLL_MS } from './job-poller';

const TABLE: TableSummary = {
  id: 94,
  schema: 'bpa',
  name: 'act_ru_task',
  objectType: 'TABLE',
  comment: null,
  aiDescription: 'Open user tasks.',
  rowEstimate: 10,
  columnCount: 3,
  schemaId: 1,
  aiStatus: 'SUGGESTED',
};

describe('AiDescriptionsComponent', () => {
  let fixture: ComponentFixture<AiDescriptionsComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<AiDescriptionsApi>;
  let toast: jasmine.SpyObj<ToastService>;

  function setup(features: AiFeature[], jobs: DescriptionJob[] = [], queue: TableSummary[] = [TABLE], channels?: AiChannelStatus[]): void {
    api = jasmine.createSpyObj<AiDescriptionsApi>('AiDescriptionsApi', ['jobs', 'job', 'startJob', 'cancelJob', 'queue', 'table', 'review', 'generate']);
    api.jobs.and.returnValue(of(jobs));
    api.queue.and.returnValue(of<Page<TableSummary>>({ items: queue, page: 0, size: 25, total: queue.length }));
    api.startJob.and.returnValue(of(4));
    api.cancelJob.and.returnValue(of(undefined));
    api.table.and.returnValue(of(descriptionView()));
    api.review.and.returnValue(of(descriptionView({ aiStatus: 'APPROVED', columns: [] })));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'info', 'warning']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AiDescriptionsApi, useValue: api },
        { provide: CatalogApi, useValue: { schemas: () => of([{ id: 1, name: 'bpa', comment: null, tables: 5, views: 1 }]) } },
        { provide: AiStatusService, useValue: fakeAiStatus(features, channels) },
        { provide: ToastService, useValue: toast },
      ],
    });
    fixture = TestBed.createComponent(AiDescriptionsComponent);
    el = fixture.nativeElement;
  }

  function settle(): void {
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
  }

  const button = (text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim() === text);

  it('explains how to turn AI on when it is off, and still shows the queue', fakeAsync(() => {
    setup([]);
    settle();
    const hint = el.querySelector('[data-test="ai-off-hint"]')!;
    for (const name of ['EASYBI_AI_ENABLED', 'EASYBI_AI_PROVIDER', 'EASYBI_AI_MODEL', 'EASYBI_AI_API_KEY', 'EASYBI_AI_BASE_URL']) {
      expect(hint.textContent).toContain(name);
    }
    expect(button('Start job')!.disabled).toBeTrue();
    expect(el.textContent).toContain('act_ru_task');
  }));

  const channel = (over: Partial<AiChannelStatus>): AiChannelStatus => ({
    name: 'METADATA', enabled: true, provider: 'OPENAI_COMPATIBLE', model: 'llama3.1:8b', embeddingModel: 'nomic-embed-text', sharedWithInteractive: false, features: [], ...over,
  });

  it('names the model of the metadata channel', fakeAsync(() => {
    setup(['TABLE_DESCRIPTIONS'], [], [TABLE], [channel({})]);
    settle();
    const line = el.querySelector('[data-test="ai-channel"]')!;
    expect(line.textContent).toContain('Using OPENAI_COMPATIBLE');
    expect(line.textContent).toContain('llama3.1:8b');
    expect(line.textContent).toContain('metadata channel');
    discardPeriodicTasks();
  }));

  it('explains how to turn the metadata channel on when only Ask is on', fakeAsync(() => {
    setup(['ASK'], [], [TABLE], [channel({ enabled: false, provider: null, model: null })]);
    settle();
    expect(el.querySelector('[data-test="ai-off-hint"]')!.textContent).toContain('EASYBI_AI_METADATA_ENABLED');
    expect(el.querySelector('[data-test="ai-channel"]')).toBeNull();
    discardPeriodicTasks();
  }));

  it('starts a job for one schema, follows its progress and reloads when done', fakeAsync(() => {
    setup(['TABLE_DESCRIPTIONS']);
    api.job.and.returnValues(of(job()), of(job({ status: 'SUCCEEDED', processed: 10, described: 9, failed: 1 })));
    settle();
    expect(el.textContent).toContain('Using OPENAI');
    const scope = el.querySelector<HTMLSelectElement>('#ai-scope')!;
    scope.value = '1';
    scope.dispatchEvent(new Event('change'));
    el.querySelector<HTMLFormElement>('form.start')!.dispatchEvent(new Event('submit'));
    expect(api.startJob).toHaveBeenCalledWith({ schemaId: 1, onlyWithoutComment: true, mode: 'MISSING', profileFirst: true, tokenBudget: null }, { silent: true });
    settle();
    const progress = el.querySelector('[data-test="job-progress"]')!;
    expect(progress.textContent).toContain('3 of 10 tables');
    expect(el.querySelector('[role="progressbar"]')!.getAttribute('aria-valuenow')).toBe('3');
    tick(JOB_POLL_MS);
    fixture.detectChanges();
    expect(toast.success).toHaveBeenCalledWith('Description job finished: 9 described, 1 failed.');
    expect(api.jobs).toHaveBeenCalledTimes(2);
    expect(api.queue).toHaveBeenCalledTimes(2);
  }));

  it('picks up a running job on load and cancels it', fakeAsync(() => {
    setup(['TABLE_DESCRIPTIONS'], [job()]);
    api.job.and.returnValue(of(job()));
    settle();
    expect(el.querySelector('[data-test="job-progress"]')).not.toBeNull();
    button('Cancel')!.click();
    settle();
    expect(api.cancelJob).toHaveBeenCalledWith(4);
    expect(button('Cancelling…')!.disabled).toBeTrue();
    discardPeriodicTasks();
  }));

  it('says when a job is already running (409)', fakeAsync(() => {
    setup(['TABLE_DESCRIPTIONS']);
    api.startJob.and.returnValue(throwError(() => new ApiError(409, 'A description job is already running')));
    settle();
    el.querySelector<HTMLFormElement>('form.start')!.dispatchEvent(new Event('submit'));
    settle();
    expect(el.textContent).toContain('already running');
  }));

  it('lists job history', fakeAsync(() => {
    setup(['TABLE_DESCRIPTIONS'], [job({ id: 3, status: 'FAILED', schema: 'bpa', lastError: 'Provider down', finishedAt: '2026-12-11T00:01:00Z' })]);
    settle();
    expect(el.textContent).toContain('Schema bpa');
    expect(el.textContent).toContain('Provider down');
    expect(el.textContent).toContain('Failed');
  }));

  it('opens a table for review and drops it from the queue once reviewed', fakeAsync(() => {
    setup(['TABLE_DESCRIPTIONS']);
    settle();
    const toggle = el.querySelector<HTMLButtonElement>('[aria-controls="review-panel-94"]')!;
    toggle.click();
    settle();
    expect(toggle.getAttribute('aria-expanded')).toBe('true');
    expect(el.querySelector('eb-description-review')).not.toBeNull();
    button('Approve all')!.click();
    settle();
    expect(api.queue).toHaveBeenCalledTimes(2);
    expect(el.querySelector('eb-description-review')).toBeNull();
  }));

  it('filters and pages the queue', fakeAsync(() => {
    setup(['TABLE_DESCRIPTIONS'], [], []);
    api.queue.and.returnValue(of({ items: [TABLE], page: 0, size: 25, total: 60 }));
    settle();
    const schema = el.querySelector<HTMLSelectElement>('#queue-schema')!;
    schema.value = '1';
    schema.dispatchEvent(new Event('change'));
    settle();
    expect(api.queue.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ schemaId: 1, page: 0 }));
    expect(el.textContent).toContain('Page 1 of 3');
    button('Next')!.click();
    settle();
    expect(api.queue.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ page: 1 }));
  }));
});
