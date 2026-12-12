import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, tick } from '@angular/core/testing';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { JoinCheck } from '@core/api/knowledge-models';
import { ToastService } from '@core/notify/toast.service';
import { JOB_POLL_MS } from '@features/ai/descriptions/job-poller';
import { of, throwError } from 'rxjs';
import { JoinCheckCardComponent } from './join-check-card.component';

function check(overrides: Partial<JoinCheck> = {}): JoinCheck {
  return {
    id: 4,
    schemaId: 1,
    status: 'SUCCEEDED',
    scored: 12,
    checked: 40,
    added: 3,
    failed: 0,
    lastError: null,
    triggeredBy: 'bi.admin',
    startedAt: '2026-12-12T07:00:00Z',
    finishedAt: '2026-12-12T07:01:00Z',
    ...overrides,
  };
}

describe('JoinCheckCardComponent', () => {
  let fixture: ComponentFixture<JoinCheckCardComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let toast: jasmine.SpyObj<ToastService>;

  function setup(canStart: boolean, latest: JoinCheck[] = [], schemaId: number | null = 1): void {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['joinChecks', 'joinCheck', 'startJoinCheck']);
    api.joinChecks.and.returnValue(of(latest));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success']);
    TestBed.configureTestingModule({ providers: [{ provide: KnowledgeApi, useValue: api }, { provide: ToastService, useValue: toast }] });
    fixture = TestBed.createComponent(JoinCheckCardComponent);
    fixture.componentRef.setInput('schemaId', schemaId);
    fixture.componentRef.setInput('canStart', canStart);
    el = fixture.nativeElement;
  }

  it('shows the last result to stewards without a start button', fakeAsync(() => {
    setup(false, [check({ failed: 2, lastError: 'invoice.x: timeout' })]);
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    expect(api.joinChecks).toHaveBeenCalledWith(1, 1);
    const result = el.querySelector('[data-test="check-result"]')!.textContent!;
    expect(result).toContain('12 suggestions checked');
    expect(result).toContain('3 new joins suggested');
    expect(result).toContain('2 could not be read');
    expect(el.textContent).toContain('invoice.x: timeout');
    expect(el.querySelector('[data-test="start-check"]')).toBeNull();
  }));

  it('starts a check and follows it to the end', fakeAsync(() => {
    setup(true);
    fixture.detectChanges();
    tick();
    api.startJoinCheck.and.returnValue(of(check({ status: 'RUNNING', scored: 1, checked: 2, finishedAt: null })));
    api.joinCheck.and.returnValues(of(check({ status: 'RUNNING', scored: 5, checked: 9, finishedAt: null })), of(check()));
    let finished: JoinCheck | undefined;
    fixture.componentInstance.finished.subscribe((j) => (finished = j));
    el.querySelector<HTMLButtonElement>('[data-test="start-check"]')!.click();
    tick();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="check-result"]')!.textContent).toContain('9 new pairs tried so far');
    expect(el.querySelector<HTMLButtonElement>('[data-test="start-check"]')!.disabled).toBeTrue();
    tick(JOB_POLL_MS);
    fixture.detectChanges();
    expect(finished?.status).toBe('SUCCEEDED');
    expect(toast.success).toHaveBeenCalledWith('Joins checked: 3 new suggestions, 12 scored.');
    discardPeriodicTasks();
  }));

  it('resumes following a check that is running, and reports failures quietly', fakeAsync(() => {
    setup(true, [check({ status: 'RUNNING', finishedAt: null })]);
    api.joinCheck.and.returnValue(of(check({ status: 'FAILED', lastError: 'source down', added: 1 })));
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    expect(api.joinCheck).toHaveBeenCalledWith(4);
    expect(el.textContent).toContain('source down');
    expect(toast.success).not.toHaveBeenCalled();
    discardPeriodicTasks();
  }));

  it('needs a schema, and copes with a load error', fakeAsync(() => {
    setup(true, [], null);
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    expect(api.joinChecks).not.toHaveBeenCalled();
    expect(el.querySelector<HTMLButtonElement>('[data-test="start-check"]')!.disabled).toBeTrue();
    expect(el.textContent).toContain('Choose a schema above first.');
    (fixture.componentInstance as unknown as { start(): void }).start();
    expect(api.startJoinCheck).not.toHaveBeenCalled();
    api.joinChecks.and.returnValue(throwError(() => new Error('down')));
    fixture.componentRef.setInput('schemaId', 2);
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="check-result"]')).toBeNull();
  }));
});
