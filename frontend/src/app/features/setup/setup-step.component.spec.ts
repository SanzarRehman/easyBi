import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SetupStatus, SetupStepId } from '@core/api/setup-models';
import { status, steps } from './setup-fixtures';
import { SetupStepComponent } from './setup-step.component';
import { SetupAction } from './setup-steps';

describe('SetupStepComponent', () => {
  let fixture: ComponentFixture<SetupStepComponent>;
  let el: HTMLElement;

  function render(id: SetupStepId, s: SetupStatus = status(), isNext = false, busy: string | null = null): void {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    fixture = TestBed.createComponent(SetupStepComponent);
    fixture.componentRef.setInput('step', s.steps.find((x) => x.id === id)!);
    fixture.componentRef.setInput('index', s.steps.findIndex((x) => x.id === id) + 1);
    fixture.componentRef.setInput('status', s);
    fixture.componentRef.setInput('isNext', isNext);
    fixture.componentRef.setInput('busy', busy);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  const buttons = () => Array.from(el.querySelectorAll<HTMLElement>('[data-test="step-action"]'));

  it('shows the number, title, state, message and counts of a step', () => {
    render('DESCRIBE', status(), true);
    const step = q('[data-test="setup-step"]')!;
    expect(step.getAttribute('data-state')).toBe('ATTENTION');
    expect(step.className).toContain('step--next');
    expect(q('.marker')!.textContent!.trim()).toBe('3');
    expect(el.textContent).toContain('Describe with AI');
    expect(q('[data-test="step-state"]')!.textContent).toContain('Needs attention');
    expect(q('[data-test="next-badge"]')).not.toBeNull();
    expect(q('[data-test="step-message"]')!.textContent).toContain('DESCRIBE message');
    expect(q('[data-test="step-counts"]')!.textContent).toContain('4 of 12');
  });

  it('the main action is primary only on the next step, and emits what to run', () => {
    render('DESCRIBE', status(), true);
    const prepare = buttons().find((b) => b.textContent!.includes('Describe with AI'))!;
    expect(prepare.className).toContain('eb-btn--primary');
    let emitted: SetupAction | undefined;
    fixture.componentInstance.act.subscribe((a) => (emitted = a));
    prepare.click();
    expect(emitted?.kind).toBe('prepare');

    render('DESCRIBE', status(), false);
    expect(buttons()[0].className).not.toContain('eb-btn--primary');
  });

  it('links go to their page; disabled main actions explain why', () => {
    render('REVIEW', status(), true);
    const inbox = buttons()[0] as HTMLAnchorElement;
    expect(inbox.tagName).toBe('A');
    expect(inbox.getAttribute('href')).toBe('/knowledge?tab=inbox&schema=9');

    render('DESCRIBE', status({ permissions: { canManage: false, canConfigureAi: false } }), true);
    const prepare = buttons()[0] as HTMLButtonElement;
    expect(prepare.disabled).toBeTrue();
    expect(q('[data-test="step-hint"]')!.textContent).toContain('model calls');
  });

  it('a done step shows a check, a running one a spinner, an unavailable one a lock', () => {
    render('CONNECT');
    expect(q('.marker eb-icon')).not.toBeNull();
    expect(q('[data-test="setup-step"]')!.className).toContain('step--done');
    render('SCAN', status({ steps: steps({ SCAN: 'IN_PROGRESS' }) }));
    expect(q('.marker eb-spinner')).not.toBeNull();
    render('RELATIONSHIPS', status({ steps: steps({ RELATIONSHIPS: 'UNAVAILABLE' }) }));
    expect(q('.marker eb-icon')).not.toBeNull();
    expect(buttons().length).toBe(0);
  });

  it('busy actions show a spinner and disable the buttons', () => {
    render('SCAN', status({ steps: steps({ SCAN: 'ATTENTION' }) }), true, 'scan');
    const scan = buttons().find((b) => b.tagName === 'BUTTON') as HTMLButtonElement;
    expect(scan.disabled).toBeTrue();
    expect(scan.querySelector('eb-spinner')).not.toBeNull();
  });

  it('shows the last scan, the description job progress and the join check', () => {
    render('SCAN');
    expect(q('[data-test="last-scan"]')!.textContent).toContain('Last scan #31');

    const running = status({
      describeJob: { id: 3, status: 'RUNNING', totalTables: 8, processed: 2, described: 2, failed: 1, startedAt: '2026-12-01T10:00:00Z', finishedAt: null, lastError: null },
      steps: steps({ DESCRIBE: 'IN_PROGRESS' }),
    });
    render('DESCRIBE', running);
    expect(q('[data-test="describe-progress"]')!.textContent).toContain('2 / 8 tables');
    expect(q('[data-test="describe-progress"]')!.textContent).toContain('1 failed');
    expect(q('[role="progressbar"]')!.getAttribute('aria-valuenow')).toBe('25');

    const failed = status({ describeJob: { ...running.describeJob!, status: 'FAILED', lastError: 'Budget reached' } });
    render('DESCRIBE', failed);
    expect(el.textContent).toContain('Last job: Budget reached');

    const checking = status({
      joinCheck: { id: 6, schemaId: 9, status: 'RUNNING', scored: 4, checked: 10, added: 0, failed: 0, lastError: null, triggeredBy: 'a', startedAt: '2026-12-01T10:00:00Z', finishedAt: null },
      steps: steps({ RELATIONSHIPS: 'IN_PROGRESS' }),
    });
    render('RELATIONSHIPS', checking);
    expect(q('[data-test="join-check"]')!.textContent).toContain('Join check #6');
  });

  it('review: admins choose what Ask may read, stewards see it', () => {
    render('REVIEW');
    let chosen: string | undefined;
    fixture.componentInstance.aiUse.subscribe((v) => (chosen = v));
    const select = q<HTMLSelectElement>('[data-test="ai-use"]')!;
    expect(select.value).toBe('DRAFTS');
    select.value = 'APPROVED_ONLY';
    select.dispatchEvent(new Event('change'));
    expect(chosen).toBe('APPROVED_ONLY');

    const s = status({ permissions: { canManage: false, canConfigureAi: false } });
    render('REVIEW', { ...s, detail: { ...s.detail!, aiUse: 'APPROVED_ONLY' } });
    expect(q('[data-test="ai-use"]')).toBeNull();
    expect(el.textContent).toContain('Only reviewed text');
  });

  it('marks optional steps', () => {
    render('TERMS');
    expect(el.textContent).toContain('Optional');
  });
});
