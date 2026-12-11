import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { EvalApi } from '@core/api/ai-admin-api.service';
import { EvalResult } from '@core/api/ai-admin-models';
import { ApiError } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { ECHARTS } from '@features/graph/testing/graph-fixtures';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { EvalResultDrawerComponent } from './eval-result-drawer.component';
import { EvalRunComponent, RUN_POLL_MS, filterResults } from './eval-run.component';
import { evalResult, evalRun } from './testing/ai-admin-fixtures';

describe('filterResults', () => {
  it('filters by outcome and difficulty', () => {
    const all = evalRun().results!;
    expect(filterResults(all, '', '').length).toBe(3);
    expect(filterResults(all, 'ERROR', '').map((r) => r.questionId)).toEqual(['q03']);
    expect(filterResults(all, '', 'HARD').map((r) => r.questionId)).toEqual(['q02']);
    expect(filterResults(all, 'ANSWERED', 'HARD')).toEqual([]);
  });
});

describe('EvalRunComponent', () => {
  let fixture: ComponentFixture<EvalRunComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<EvalApi>;
  let dialogs: jasmine.SpyObj<DialogService>;
  let toast: jasmine.SpyObj<ToastService>;
  let crumbs: jasmine.SpyObj<BreadcrumbService>;

  beforeEach(() => {
    api = jasmine.createSpyObj<EvalApi>('EvalApi', ['run', 'cancel']);
    api.run.and.returnValue(of(evalRun()));
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['open']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['info', 'error']);
    crumbs = jasmine.createSpyObj<BreadcrumbService>('BreadcrumbService', ['set']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        ECHARTS,
        { provide: EvalApi, useValue: api },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
        { provide: BreadcrumbService, useValue: crumbs },
      ],
    });
  });

  function render(id = '8'): void {
    fixture = TestBed.createComponent(EvalRunComponent);
    fixture.componentRef.setInput('id', id);
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  const questions = () => Array.from(el.querySelectorAll<HTMLElement>('[data-test="result-row"]')).map((r) => r.dataset['question']);

  it('shows the setup, the metric tiles and the outcome counts', fakeAsync(() => {
    render();
    expect(api.run).toHaveBeenCalledWith(8);
    expect(q('h1')!.textContent).toContain('Run #8');
    expect(crumbs.set).toHaveBeenCalledWith([{ label: 'Accuracy', url: '/admin/ai-accuracy' }, { label: 'Run #8', url: null }]);
    const setup = q('[data-test="run-setup"]')!.textContent!;
    expect(setup).toContain('gpt-5-mini');
    expect(setup).toContain('ask-v7');
    expect(setup).toContain('Hybrid (keywords and meaning)');
    expect(setup).toContain('10');
    expect(q('[data-metric="meanRecallAtK"]')!.textContent).toContain('90%');
    expect(q('[data-metric="meanDefinitionScore"]')!.textContent).toContain('75%');
    expect(q('[data-metric="resultMatchRate"]')!.textContent).toContain('60%');
    expect(q('[data-test="run-outcomes"]')!.textContent).toContain('7 answered');
    expect(q('[data-test="run-outcomes"]')!.textContent).toContain('5 result checks');
    expect(q('[data-test="run-cancel"]')).toBeNull();
    expect(q('[data-test="run-progress"]')!.textContent).toContain('3 of 3');
  }));

  it('breaks the scores down by difficulty and category with a table for screen readers', fakeAsync(() => {
    render();
    const byDifficulty = q('[data-test="run-by-difficulty"]')!;
    expect(byDifficulty.querySelector('eb-eval-breakdown-chart')).not.toBeNull();
    expect(Array.from(byDifficulty.querySelectorAll('tbody th')).map((th) => th.textContent!.trim())).toEqual(['EASY', 'HARD']);
    expect(byDifficulty.querySelector('tbody')!.textContent).toContain('20%');
    expect(Array.from(q('[data-test="run-by-category"]')!.querySelectorAll('tbody th')).map((th) => th.textContent!.trim())).toEqual(['filter', 'aggregate']);
  }));

  it('lists every question with outcome, scores per part and errors, and filters them', fakeAsync(() => {
    render();
    expect(questions()).toEqual(['q01', 'q02', 'q03']);
    const first = q('[data-question="q01"]')!.textContent!;
    expect(first).toContain('Answered');
    expect(first).toContain('90%');
    expect(first).toContain('66.7%');
    expect(first).toContain('OK');
    expect(q('[data-question="q02"]')!.textContent).toContain('Asked back');
    expect(q('[data-question="q02"]')!.textContent).toContain('Not run');
    expect(q('[data-question="q03"]')!.textContent).toContain('Provider timed out');
    expect(q('[data-question="q03"]')!.textContent).toContain('Failed');

    const outcome = q<HTMLSelectElement>('[data-test="filter-outcome"]')!;
    outcome.value = 'ERROR';
    outcome.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(questions()).toEqual(['q03']);
    const difficulty = q<HTMLSelectElement>('[data-test="filter-difficulty"]')!;
    expect(Array.from(difficulty.options).map((o) => o.value)).toEqual(['', 'EASY', 'HARD', 'MEDIUM']);
    difficulty.value = 'HARD';
    difficulty.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(el.textContent).toContain('No questions match');
  }));

  it('opens a question in a drawer at the right edge', fakeAsync(() => {
    render();
    q<HTMLButtonElement>('[data-question="q01"] [data-test="result-open"]')!.click();
    expect(dialogs.open).toHaveBeenCalledWith(EvalResultDrawerComponent, jasmine.objectContaining({ questionId: 'q01' }), jasmine.objectContaining({ panelClass: 'eb-drawer-panel', ariaLabelledBy: 'eval-result-title' }));
  }));

  it('follows a running run, can cancel it and stops polling when it ends', fakeAsync(() => {
    const running = evalRun({ status: 'RUNNING', processed: 1, finishedAt: null, metrics: null, results: [evalResult()] });
    api.run.and.returnValues(of(running), of(running), of({ ...running, processed: 2 }), of(evalRun({ status: 'CANCELLED' })));
    api.cancel.and.returnValue(of(undefined));
    render();
    expect(q('[data-test="run-running"]')!.textContent).toContain('Asking question 2 of 3');
    expect(q('[data-test="run-metrics"]')).toBeNull();
    q<HTMLButtonElement>('[data-test="run-cancel"]')!.click();
    tick();
    fixture.detectChanges();
    expect(api.cancel).toHaveBeenCalledWith(8, { silent: true });
    expect(toast.info).toHaveBeenCalled();
    tick(RUN_POLL_MS);
    fixture.detectChanges();
    expect(q('[data-test="run-progress"]')!.textContent).toContain('2 of 3');
    tick(RUN_POLL_MS);
    fixture.detectChanges();
    expect(q('[data-test="run-running"]')).toBeNull();
    expect(q('[data-test="run-cancel"]')).toBeNull();
    const calls = api.run.calls.count();
    tick(RUN_POLL_MS * 3);
    expect(api.run.calls.count()).toBe(calls);
    discardPeriodicTasks();
  }));

  it('a failed cancel says so', fakeAsync(() => {
    api.run.and.returnValue(of(evalRun({ status: 'RUNNING', finishedAt: null })));
    api.cancel.and.returnValue(throwError(() => new ApiError(409, 'Already finished')));
    render();
    q<HTMLButtonElement>('[data-test="run-cancel"]')!.click();
    tick();
    expect(toast.error).toHaveBeenCalledWith('Already finished', 'Could not cancel');
    fixture.destroy();
    discardPeriodicTasks();
  }));

  it('shows the error of a failed run, a run without results and a load error', fakeAsync(() => {
    api.run.and.returnValue(of(evalRun({ status: 'FAILED', lastError: 'Gold set changed', results: null, retrievalConfig: { mode: 'KEYWORD_ONLY' }, options: { execute: false } })));
    render();
    expect(q('[data-test="run-error"]')!.textContent).toContain('Gold set changed');
    expect(el.textContent).toContain('This run has no results.');
    expect(q('[data-test="run-setup"]')!.textContent).toContain('Keywords only');
    api.run.and.returnValue(throwError(() => new ApiError(404, 'Not found')));
    render('99');
    expect(el.textContent).toContain('Could not load this run');
  }));
});

describe('EvalResultDrawerComponent', () => {
  function render(result: EvalResult): HTMLElement {
    const ref = { close: jasmine.createSpy('close') };
    TestBed.configureTestingModule({ providers: [{ provide: DialogRef, useValue: ref }, { provide: DIALOG_DATA, useValue: result }] });
    const fixture = TestBed.createComponent(EvalResultDrawerComponent);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    el.querySelector<HTMLButtonElement>('button[aria-label="Close"]')!.click();
    expect(ref.close).toHaveBeenCalled();
    return el;
  }

  it('shows the scores per part and the drafted query JSON', () => {
    const el = render(evalResult({ draft: { datasetId: null, proposedDataset: { name: 'tasks' }, query: { a: 1 }, title: null } }));
    expect(el.querySelector('h2')!.textContent).toContain('How many open tasks');
    expect(el.textContent).toContain('Answered');
    expect(el.textContent).toContain('Filters');
    expect(el.textContent).toContain('66.7%');
    expect(el.querySelector('[data-test="drawer-query"]')!.textContent).toContain('"a": 1');
    expect(el.textContent).toContain('Proposed dataset');
    expect(el.textContent).toContain('bpa_final_1.act_ru_task');
    expect(el.querySelector('[data-test="drawer-clarification"]')).toBeNull();
  });

  it('shows the clarification and the error when Ask asked back or failed', () => {
    const el = render(
      evalResult({
        outcome: 'CLARIFICATION',
        components: null,
        retrievedTables: null,
        executed: false,
        resultMatch: null,
        exactMatch: true,
        repairRounds: null,
        millis: null,
        error: 'Partial answer',
        draft: { datasetId: null, proposedDataset: null, query: null, title: null, clarification: { question: 'Which kind?', options: ['Open', 'All'] } },
      }),
    );
    expect(el.querySelector('[data-test="drawer-clarification"]')!.textContent).toContain('Which kind?');
    expect(el.querySelectorAll('[data-test="drawer-clarification"] li').length).toBe(2);
    expect(el.textContent).toContain('No query was drafted.');
    expect(el.textContent).toContain('Partial answer');
    expect(el.textContent).toContain('Not run');
    expect(el.textContent).toContain('0 repair rounds');
  });
});
