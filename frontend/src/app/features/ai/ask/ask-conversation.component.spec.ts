import { QueryApi } from '@core/api/query-api.service';
import { ConversationApi } from '@core/api/conversation-api.service';
import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AskContext } from '@core/ai/ai-panel.service';
import { AiApi } from '@core/api/ai-api.service';
import { AskResponse, Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ECHARTS, fakeAuth } from '@features/reports/testing/report-fixtures';
import { NEVER, Subject } from 'rxjs';
import { askAnswer, clarificationAnswer, proposedAnswer } from '../testing/ai-fixtures';
import { AskActions } from './ask-actions.service';
import { AskConversationComponent } from './ask-conversation.component';
import { AskSession } from './ask-session.service';

@Component({
  imports: [AskConversationComponent],
  template: `<eb-ask-conversation [context]="context()" [initialQuestion]="initial" [autoSend]="autoSend" />`,
})
class HostComponent {
  context = signal<AskContext>({ workspaceId: 5, myRole: 'CONTRIBUTOR', datasetId: 2, datasetName: 'Tasks' });
  initial: string | null = null;
  autoSend = false;
}

describe('AskConversationComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let el: HTMLElement;
  let answers: Subject<AskResponse>[];
  let ask: jasmine.Spy;
  let actions: jasmine.SpyObj<AskActions>;

  function render(roles: Role[] = ['ANALYST'], initial: string | null = null, autoSend = false): void {
    answers = [];
    ask = jasmine.createSpy('ask').and.callFake(() => {
      const s = new Subject<AskResponse>();
      answers.push(s);
      return s;
    });
    actions = jasmine.createSpyObj<AskActions>('AskActions', ['openInDesigner', 'save', 'addToDashboard']);
    actions.save.and.resolveTo(null);
    actions.addToDashboard.and.resolveTo();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        ECHARTS,
        { provide: ConversationApi, useValue: {} },
        { provide: QueryApi, useValue: { run: () => NEVER } },
        { provide: AiApi, useValue: { ask } },
        { provide: AskActions, useValue: actions },
        { provide: AuthService, useValue: fakeAuth(roles) },
      ],
    });
    fixture = TestBed.createComponent(HostComponent);
    fixture.componentInstance.initial = initial;
    fixture.componentInstance.autoSend = autoSend;
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const box = () => el.querySelector<HTMLTextAreaElement>('#ask-question')!;
  const live = () => el.querySelector('[data-test="ask-live"]')!.textContent!.trim();
  const buttonNamed = (text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim().startsWith(text));

  function type(text: string): void {
    box().value = text;
    box().dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function press(key: string, shiftKey = false): KeyboardEvent {
    const event = new KeyboardEvent('keydown', { key, shiftKey, cancelable: true });
    box().dispatchEvent(event);
    fixture.detectChanges();
    return event;
  }

  it('shows examples first and fills the box from one', () => {
    render();
    expect(el.textContent).toContain('Ask a question in plain words');
    buttonNamed('How many tasks')!.click();
    fixture.detectChanges();
    expect(box().value).toContain('How many tasks');
  });

  it('sends with Enter over the page dataset, Shift+Enter does not send', () => {
    render();
    type('Tasks per month?');
    expect(press('Enter', true).defaultPrevented).toBeFalse();
    expect(ask).not.toHaveBeenCalled();
    expect(press('Enter').defaultPrevented).toBeTrue();
    expect(ask).toHaveBeenCalledWith({ workspaceId: 5, question: 'Tasks per month?', datasetId: 2, run: true });
    expect(box().value).toBe('');
    expect(live()).toContain('Asking');
    expect(el.textContent).toContain('Thinking about your question');
  });

  it('can widen the question to the whole workspace', () => {
    render();
    const scope = el.querySelector<HTMLInputElement>('.scope input')!;
    scope.checked = false;
    scope.dispatchEvent(new Event('change'));
    type('Anything');
    el.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'));
    expect(ask.calls.mostRecent().args[0].datasetId).toBeNull();
  });

  it('renders an answer with AI label, preview, assumptions, warnings and actions', async () => {
    render();
    type('q');
    press('Enter');
    answers[0].next(askAnswer());
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(live()).toBe('AI answer ready: Tasks per month.');
    expect(el.textContent).toContain('AI-generated draft');
    expect(el.textContent).toContain('Counts tasks by the month');
    expect(el.textContent).toContain('Assumptions');
    expect(el.textContent).toContain('Months without tasks are not shown');
    expect(el.querySelector('eb-chart')).not.toBeNull();
    expect(buttonNamed('Add to dashboard')).toBeUndefined();
    buttonNamed('Open in designer')!.click();
    buttonNamed('Save report')!.click();
    expect(actions.openInDesigner).toHaveBeenCalled();
    expect(actions.save).toHaveBeenCalled();
  });

  it('shows a clarification with its options, and a choice answers it by id and index', async () => {
    render();
    type('Tasks per process');
    press('Enter');
    answers[0].next(clarificationAnswer());
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    const block = el.querySelector('[data-test="ask-clarification"]')!;
    expect(block.textContent).toContain('Which join should be used?');
    expect(el.querySelector('eb-chart')).toBeNull();
    expect(buttonNamed('Open in designer')).toBeUndefined();
    const options = Array.from(el.querySelectorAll<HTMLButtonElement>('[data-test="ask-clarification-option"]'));
    expect(options.map((b) => b.textContent!.trim())).toEqual(['act_ru_task.proc_def_id_ → act_re_procdef.id_', 'act_ru_task.execution_id_ → act_ru_execution.id_']);
    options[1].click();
    fixture.detectChanges();
    expect(ask).toHaveBeenCalledTimes(2);
    expect(ask.calls.mostRecent().args[0]).toEqual(
      jasmine.objectContaining({ workspaceId: 5, question: 'Tasks per process', datasetId: 2, clarificationId: 31, choice: 1, run: true }),
    );
    // The clarification shows the choice instead of its buttons; the new turn shows what it answers.
    expect(el.querySelector('[data-test="ask-clarification-chosen"]')!.textContent).toContain('act_ru_task.execution_id_ → act_ru_execution.id_');
    expect(el.querySelectorAll('[data-test="ask-clarification-option"]').length).toBe(0);
    expect(el.querySelector('[data-test="ask-choice"]')!.textContent).toContain('act_ru_task.execution_id_');
    // While the second question is open, another choice is ignored.
    options[0].click();
    expect(ask).toHaveBeenCalledTimes(2);
    answers[1].next(askAnswer());
    fixture.detectChanges();
    expect(el.querySelectorAll('eb-chart').length).toBe(1);
  });

  it('a clarification without an id cannot be answered by a click', async () => {
    render();
    type('Tasks per process');
    press('Enter');
    const old = clarificationAnswer();
    answers[0].next({ ...old, clarification: { question: old.clarification!.question, options: old.clarification!.options } });
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(el.querySelectorAll('[data-test="ask-clarification-option"]').length).toBe(0);
    expect(el.querySelector('[data-test="ask-clarification"]')!.textContent).toContain('Ask again naming the join');
  });

  it('offers Add to dashboard from a dashboard editor', () => {
    render();
    const add = jasmine.createSpy('add');
    fixture.componentInstance.context.set({ workspaceId: 5, myRole: 'ADMIN', addToDashboard: add });
    fixture.detectChanges();
    type('q');
    press('Enter');
    answers[0].next(askAnswer());
    fixture.detectChanges();
    buttonNamed('Add to dashboard')!.click();
    expect(actions.addToDashboard).toHaveBeenCalledWith(jasmine.anything(), add);
  });

  it('offers a one-step Save report for a proposed dataset to dataset builders only', () => {
    render();
    type('q');
    press('Enter');
    answers[0].next(proposedAnswer());
    fixture.detectChanges();
    expect(el.textContent).toContain('New dataset proposed');
    expect(el.textContent).toContain('Save the report to create the dataset and see a preview');
    const save = buttonNamed('Save report')!;
    expect(save.classList).toContain('eb-btn--primary');
    save.click();
    expect(actions.save).toHaveBeenCalled();
    expect(buttonNamed('Open in designer')).toBeUndefined();
    expect(buttonNamed('Create dataset')).toBeUndefined();
  });

  it('adds an answer with a proposed dataset to the dashboard in one action', () => {
    render();
    const add = jasmine.createSpy('add');
    fixture.componentInstance.context.set({ workspaceId: 5, myRole: 'CONTRIBUTOR', addToDashboard: add });
    fixture.detectChanges();
    type('q');
    press('Enter');
    answers[0].next(proposedAnswer());
    fixture.detectChanges();
    buttonNamed('Add to dashboard')!.click();
    expect(actions.addToDashboard).toHaveBeenCalledWith(jasmine.anything(), add);
  });

  it('shows no edit actions to workspace viewers', () => {
    render(['VIEWER']);
    fixture.componentInstance.context.set({ workspaceId: 5, myRole: 'VIEWER' });
    fixture.detectChanges();
    type('q');
    press('Enter');
    answers[0].next(proposedAnswer());
    fixture.detectChanges();
    expect(buttonNamed('Save report')).toBeUndefined();
    expect(el.textContent).toContain('needs dataset-building rights');
  });

  it('shows errors with a retry when it may help, and clears the history', () => {
    render();
    type('q');
    press('Enter');
    answers[0].error(new ApiError(504, 'slow'));
    fixture.detectChanges();
    expect(live()).toContain('could not answer');
    expect(el.textContent).toContain('took too long');
    buttonNamed('Try again')!.click();
    expect(ask).toHaveBeenCalledTimes(2);
    buttonNamed('Clear')!.click();
    fixture.detectChanges();
    expect(TestBed.inject(AskSession).turns().length).toBe(0);
  });

  it('prefills an initial question and counts characters', async () => {
    render(['ANALYST'], 'From home');
    await fixture.whenStable();
    fixture.detectChanges();
    expect(box().value).toBe('From home');
    expect(el.textContent).toContain(`${1000 - 'From home'.length} characters left`);
  });

  it('does not send the initial question by itself', async () => {
    render(['ANALYST'], 'From home');
    await fixture.whenStable();
    expect(ask).not.toHaveBeenCalled();
  });

  it('sends the initial question on first render with autoSend', async () => {
    render(['ANALYST'], '  Tasks per month?  ', true);
    await fixture.whenStable();
    fixture.detectChanges();
    expect(ask).toHaveBeenCalledOnceWith({ workspaceId: 5, question: 'Tasks per month?', datasetId: 2, run: true });
    expect(box().value).toBe('');
    expect(live()).toContain('Asking');
  });
});
