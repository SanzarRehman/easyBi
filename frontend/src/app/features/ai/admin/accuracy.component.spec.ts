import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { EvalApi } from '@core/api/ai-admin-api.service';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { WorkspaceView } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { AccuracyComponent, MAX_K, RUNS_POLL_MS, mix, runFormError } from './accuracy.component';
import { evalRun, goldSet } from './testing/ai-admin-fixtures';

describe('accuracy helpers', () => {
  it('sorts a count map largest first', () => {
    expect(mix({ b: 1, a: 1, c: 3 })).toEqual([
      { name: 'c', count: 3 },
      { name: 'a', count: 1 },
      { name: 'b', count: 1 },
    ]);
    expect(mix(null)).toEqual([]);
  });

  it('checks the run settings', () => {
    const ok = { goldSetId: 'g', workspaceId: 1, limit: null, k: 10 };
    expect(runFormError(ok)).toBeNull();
    expect(runFormError({ ...ok, goldSetId: '' })).toContain('gold set');
    expect(runFormError({ ...ok, workspaceId: null })).toContain('space');
    expect(runFormError({ ...ok, limit: 0 })).toContain('question limit');
    expect(runFormError({ ...ok, limit: 2.5 })).toContain('question limit');
    expect(runFormError({ ...ok, k: null })).toContain(`1 to ${MAX_K}`);
    expect(runFormError({ ...ok, k: MAX_K + 1 })).toContain(`1 to ${MAX_K}`);
  });
});

describe('AccuracyComponent', () => {
  let fixture: ComponentFixture<AccuracyComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<EvalApi>;
  let workspaces: jasmine.SpyObj<WorkspaceApi>;
  let navigate: jasmine.Spy;

  beforeEach(() => {
    api = jasmine.createSpyObj<EvalApi>('EvalApi', ['goldSets', 'start', 'runs', 'run', 'cancel']);
    api.goldSets.and.returnValue(of([goldSet(), goldSet({ id: 'hr', name: 'HR questions', description: null, schema: null, categories: Object.fromEntries(Array.from({ length: 12 }, (_, i) => [`c${i}`, 1])) })]));
    api.runs.and.returnValue(of([evalRun(), evalRun({ id: 7, retrievalConfig: { mode: 'KEYWORD_ONLY' }, goldSetId: 'gone', promptVersion: null, triggeredBy: null, metrics: null }), evalRun({ id: 6, retrievalConfig: null })]));
    workspaces = jasmine.createSpyObj<WorkspaceApi>('WorkspaceApi', ['list']);
    workspaces.list.and.returnValue(of([{ id: 1, name: 'Operations' }, { id: 2, name: 'Finance' }] as unknown as WorkspaceView[]));
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: EvalApi, useValue: api }, { provide: WorkspaceApi, useValue: workspaces }] });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
  });

  function render(): void {
    fixture = TestBed.createComponent(AccuracyComponent);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  function set(selector: string, value: string, event = 'input'): void {
    const input = q<HTMLInputElement | HTMLSelectElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event(event));
    fixture.detectChanges();
  }
  function submit(): void {
    q('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
  }

  it('lists gold sets with questions by difficulty and category', fakeAsync(() => {
    render();
    const sets = el.querySelectorAll('[data-test="gold-set"]');
    expect(sets.length).toBe(2);
    expect(sets[0].textContent).toContain('BPA core questions');
    expect(sets[0].textContent).toContain('40');
    expect(sets[0].textContent).toContain('bpa_final_1');
    expect(sets[0].textContent).toContain('Medium 20');
    expect(sets[1].textContent).toContain('+2 more');
  }));

  it('lists runs with model, prompt, retrieval and scores; links to each run', fakeAsync(() => {
    render();
    const rows = el.querySelectorAll<HTMLElement>('[data-test="run-row"]');
    expect(rows.length).toBe(3);
    expect(rows[0].textContent).toContain('BPA core questions');
    expect(rows[0].textContent).toContain('gpt-5-mini');
    expect(rows[0].textContent).toContain('ask-v7');
    expect(rows[0].textContent).toContain('Hybrid');
    expect(rows[0].textContent).toContain('75%');
    expect(rows[0].querySelector('a')!.getAttribute('href')).toBe('/admin/ai-accuracy/runs/8');
    expect(rows[1].textContent).toContain('gone');
    expect(rows[1].textContent).toContain('Keywords only');
    expect(rows[2].textContent).toContain('—');
  }));

  it('starts a run with the chosen settings and opens it', fakeAsync(() => {
    api.start.and.returnValue(of(evalRun({ id: 12, status: 'RUNNING' })));
    render();
    set('[data-test="run-gold-set"]', 'hr', 'change');
    set('[data-test="run-workspace"]', '2', 'change');
    set('[data-test="run-limit"]', '5');
    set('[data-test="run-k"]', '20');
    q<HTMLInputElement>('[data-test="run-execute"]')!.click();
    fixture.detectChanges();
    submit();
    expect(api.start).toHaveBeenCalledWith({ goldSetId: 'hr', workspaceId: 2, limit: 5, k: 20, execute: false, strictSchema: false });
    expect(navigate).toHaveBeenCalledWith(['/admin/ai-accuracy/runs', 12]);
  }));

  it('blocks bad settings', fakeAsync(() => {
    render();
    set('[data-test="run-k"]', '');
    expect(q<HTMLButtonElement>('[data-test="run-start"]')!.disabled).toBeTrue();
    expect(el.textContent).toContain(`k must be a whole number from 1 to ${MAX_K}.`);
    submit();
    expect(api.start).not.toHaveBeenCalled();
  }));

  it('explains that an AI provider must be configured when AI is off', fakeAsync(() => {
    api.start.and.returnValue(throwError(() => new ApiError(503, 'AI is disabled')));
    render();
    submit();
    expect(q('[data-test="eval-ai-off"]')!.textContent).toContain('Configure an AI provider first');
    expect(q('[data-test="eval-ai-off"]')!.textContent).toContain('EASYBI_AI_PROVIDER');
    expect(navigate).not.toHaveBeenCalled();
  }));

  it('shows a running run and other errors', fakeAsync(() => {
    api.start.and.returnValue(throwError(() => new ApiError(409, 'x', { title: 'Conflict', status: 409, detail: 'Run 7 is running.' } as never)));
    render();
    submit();
    expect(q('[data-test="eval-start-error"]')!.textContent).toContain('Run 7 is running.');
    api.start.and.returnValue(throwError(() => new ApiError(409, 'x')));
    submit();
    expect(q('[data-test="eval-start-error"]')!.textContent).toContain('A run is already going');
    api.start.and.returnValue(throwError(() => new ApiError(400, 'Unknown gold set')));
    submit();
    expect(q('[data-test="eval-start-error"]')!.textContent).toContain('Unknown gold set');
  }));

  it('compares two runs', fakeAsync(() => {
    render();
    const boxes = () => el.querySelectorAll<HTMLInputElement>('[data-test="run-row"] input[type="checkbox"]');
    expect(q<HTMLButtonElement>('[data-test="runs-compare"]')!.disabled).toBeTrue();
    const toggle = (i: number) => {
      boxes()[i].click();
      fixture.detectChanges();
    };
    toggle(0);
    toggle(1);
    toggle(2);
    expect(boxes()[0].checked).toBeFalse();
    expect(el.textContent).toContain('2 of 2 chosen');
    toggle(2);
    toggle(0);
    q<HTMLButtonElement>('[data-test="runs-compare"]')!.click();
    expect(navigate).toHaveBeenCalledWith(['/admin/ai-accuracy/compare'], { queryParams: { a: 7, b: 8 } });
  }));

  it('follows running runs until they finish', fakeAsync(() => {
    api.runs.and.returnValues(of([evalRun({ status: 'RUNNING', processed: 1 })]), of([evalRun({ status: 'RUNNING', processed: 2 })]), of([evalRun()]));
    render();
    expect(q('[data-test="run-row"]')!.textContent).toContain('1 / 3');
    tick(RUNS_POLL_MS);
    fixture.detectChanges();
    expect(q('[data-test="run-row"]')!.textContent).toContain('2 / 3');
    tick(RUNS_POLL_MS);
    fixture.detectChanges();
    expect(q('[data-test="run-row"]')!.textContent).toContain('3 / 3');
    tick(RUNS_POLL_MS * 2);
    expect(api.runs).toHaveBeenCalledTimes(3);
    discardPeriodicTasks();
  }));

  it('shows empty and error states', fakeAsync(() => {
    api.goldSets.and.returnValue(of([]));
    api.runs.and.returnValue(of([]));
    workspaces.list.and.returnValue(throwError(() => new ApiError(500, 'x')));
    render();
    expect(el.textContent).toContain('No gold sets');
    expect(el.textContent).toContain('No runs yet');
    expect(el.textContent).toContain('No spaces');
    api.goldSets.and.returnValue(throwError(() => new ApiError(403, 'x')));
    api.runs.and.returnValue(throwError(() => new ApiError(500, 'x')));
    render();
    expect(el.textContent).toContain('Could not load the gold sets');
    expect(el.textContent).toContain('Could not load the runs');
  }));
});
