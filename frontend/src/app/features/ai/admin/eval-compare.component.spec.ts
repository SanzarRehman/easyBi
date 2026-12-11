import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { EvalApi } from '@core/api/ai-admin-api.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { EvalCompareComponent, questionChanges, setupRows } from './eval-compare.component';
import { evalResult, evalRun, metrics } from './testing/ai-admin-fixtures';

describe('eval compare helpers', () => {
  it('lists questions whose score moved, largest change first', () => {
    const a = [evalResult({ questionId: 'q1', definitionScore: 0.5 }), evalResult({ questionId: 'q2', definitionScore: 0.9 }), evalResult({ questionId: 'q3', definitionScore: null })];
    const b = [evalResult({ questionId: 'q1', definitionScore: 0.6 }), evalResult({ questionId: 'q2', definitionScore: 0.9 }), evalResult({ questionId: 'q3', definitionScore: 0.4 }), evalResult({ questionId: 'q4' })];
    expect(questionChanges(a, b).map((c) => [c.questionId, Math.round(c.delta * 10) / 10])).toEqual([
      ['q3', 0.4],
      ['q1', 0.1],
    ]);
  });

  it('marks setup differences', () => {
    const rows = setupRows(evalRun(), evalRun({ model: 'gpt-5', options: null, embeddingModel: null }));
    expect(rows.find((r) => r.label === 'Model')).toEqual({ label: 'Model', a: 'gpt-5-mini', b: 'gpt-5', differs: true });
    expect(rows.find((r) => r.label === 'k')).toEqual({ label: 'k', a: '10', b: '—', differs: true });
    expect(rows.find((r) => r.label === 'Gold set')!.differs).toBeFalse();
  });
});

describe('EvalCompareComponent', () => {
  let fixture: ComponentFixture<EvalCompareComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<EvalApi>;

  beforeEach(() => {
    api = jasmine.createSpyObj<EvalApi>('EvalApi', ['run']);
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: EvalApi, useValue: api }] });
  });

  function render(a: string | null, b: string | null): void {
    fixture = TestBed.createComponent(EvalCompareComponent);
    fixture.componentRef.setInput('a', a);
    fixture.componentRef.setInput('b', b);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);

  it('shows both runs with the change of every score', fakeAsync(() => {
    api.run.and.callFake((id: number) =>
      of(
        id === 7
          ? evalRun({ id: 7, model: 'gpt-5', metrics: { ...metrics({ meanDefinitionScore: 0.5, exactMatchRate: 0.5, resultMatchRate: null }) } })
          : evalRun({ results: [evalResult({ definitionScore: 0.75 })] }),
      ),
    );
    render('7', '8');
    expect(api.run).toHaveBeenCalledWith(7);
    expect(api.run).toHaveBeenCalledWith(8);
    const score = q('[data-metric="meanDefinitionScore"]')!;
    expect(score.textContent).toContain('50%');
    expect(score.textContent).toContain('75%');
    expect(score.querySelector('[data-test="compare-delta"]')!.textContent).toContain('+25 pts');
    expect(score.querySelector('[data-test="compare-delta"]')!.classList).toContain('up');
    expect(q('[data-metric="exactMatchRate"] [data-test="compare-delta"]')!.classList).toContain('down');
    expect(q('[data-metric="resultMatchRate"] [data-test="compare-delta"]')!.textContent).toContain('—');
    expect(q('[data-test="compare-setup"]')!.textContent).toContain('differs');
    expect(el.querySelectorAll('[data-test="compare-question"]').length).toBe(1);
    expect(q('[data-test="compare-question"]')!.textContent).toContain('-15 pts');
    expect(q('a[href="/admin/ai-accuracy/runs/7"]')).not.toBeNull();
  }));

  it('says when no question moved', fakeAsync(() => {
    api.run.and.returnValue(of(evalRun()));
    render('8', '8');
    expect(el.textContent).toContain('No question moved');
  }));

  it('asks for two runs, and shows a load error', fakeAsync(() => {
    render(null, '8');
    expect(el.textContent).toContain('Choose two runs');
    expect(api.run).not.toHaveBeenCalled();
    api.run.and.returnValue(throwError(() => new ApiError(404, 'Not found')));
    render('7', '8');
    expect(el.textContent).toContain('Could not load the runs');
  }));
});
