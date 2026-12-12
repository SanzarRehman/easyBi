import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { ConversationList } from '@core/ai/conversation-list.service';
import { AiApi } from '@core/api/ai-api.service';
import { ConversationApi } from '@core/api/conversation-api.service';
import { ConversationDetail, Role } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { workspace } from '@features/library/testing/library-fixtures';
import { ECHARTS, fakeAuth } from '@features/reports/testing/report-fixtures';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { WorkspaceContext } from '@shared/workspace/workspace-context.service';
import { NEVER, Observable, Subject, of, throwError } from 'rxjs';
import { memoryStorage } from '../../../layout/testing/shell-fakes';
import { AI_RESULT, choiceExchange, clarificationAnswer, conversationDetail, exchange } from '../testing/ai-fixtures';
import { AskActions } from './ask-actions.service';
import { ConversationPageComponent } from './conversation-page.component';

describe('ConversationPageComponent', () => {
  let fixture: ComponentFixture<ConversationPageComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConversationApi>;
  let navigate: jasmine.Spy;
  let confirm: jasmine.Spy;
  let reload: jasmine.Spy;
  let toast: jasmine.SpyObj<ToastService>;

  interface Options {
    id?: string | null;
    query?: Record<string, string>;
    get?: Observable<ConversationDetail>;
    roles?: Role[];
  }

  async function render(options: Options = {}): Promise<void> {
    api = jasmine.createSpyObj<ConversationApi>('ConversationApi', ['get', 'create', 'ask', 'choose', 'update', 'delete']);
    api.get.and.returnValue(options.get ?? of(conversationDetail(9, [...exchange(1, 'Tasks per month?'), ...exchange(3, 'And per owner?')])));
    api.update.and.callFake((id, patch) => of(conversationDetail(id, undefined, { title: patch.title ?? 'x', titleCustom: true })));
    api.delete.and.returnValue(of(undefined));
    api.create.and.returnValue(NEVER);
    confirm = jasmine.createSpy('confirm').and.resolveTo(true);
    reload = jasmine.createSpy('reload');
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error', 'info']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        ECHARTS,
        { provide: ConversationApi, useValue: api },
        { provide: AiApi, useValue: { ask: () => NEVER } },
        { provide: QueryApi, useValue: { run: () => of(AI_RESULT) } },
        { provide: WorkspaceApi, useValue: { list: () => of([workspace(1, 'Sales', 'ADMIN'), workspace(2, 'Ops', 'VIEWER')]) } },
        { provide: AuthService, useValue: fakeAuth(options.roles ?? ['ANALYST']) },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
        { provide: AskActions, useValue: jasmine.createSpyObj<AskActions>('AskActions', ['openInDesigner', 'saveAsReport', 'createDataset']) },
        { provide: DialogService, useValue: { confirm } },
        { provide: ConversationList, useValue: { reload } },
        { provide: ToastService, useValue: toast },
      ],
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(ConversationPageComponent);
    if (options.id) fixture.componentRef.setInput('conversationId', options.id);
    for (const [k, v] of Object.entries(options.query ?? {})) fixture.componentRef.setInput(k, v);
    el = fixture.nativeElement;
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const box = () => el.querySelector<HTMLTextAreaElement>('#ask-question')!;
  const answers = () => Array.from(el.querySelectorAll('eb-ask-answer'));
  const button = (name: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim() === name);

  function type(text: string): void {
    box().value = text;
    box().dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  it('shows the rating of a stored answer under it', async () => {
    const [q, a] = exchange(1, 'Tasks per month?');
    await render({ id: '9', get: of(conversationDetail(9, [q, { ...a, feedback: { rating: 'UP', reason: null, comment: null } }])) });
    const up = el.querySelector<HTMLButtonElement>('[data-test="feedback-up"]')!;
    expect(up.getAttribute('aria-pressed')).toBe('true');
    expect(el.querySelector('[data-test="feedback-thanks"]')!.textContent).toContain('right');
  });

  describe('new conversation', () => {
    it('asks for a question in a chosen space, with examples', async () => {
      await render();
      expect(el.querySelector('h1')!.textContent).toBe('Ask a question about your data');
      expect(el.querySelector('#ask-workspace')).not.toBeNull();
      expect(el.querySelectorAll('.chip').length).toBe(3);
      (el.querySelector('.chip') as HTMLButtonElement).click();
      fixture.detectChanges();
      expect(box().value).toContain('tasks');
      expect(api.get).not.toHaveBeenCalled();
    });

    it('the first question creates the conversation and moves to its address', async () => {
      const reply = new Subject<ConversationDetail>();
      await render();
      api.create.and.returnValue(reply);
      type('Tasks per month?');
      box().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', cancelable: true }));
      await settle();
      expect(api.create).toHaveBeenCalledWith(jasmine.objectContaining({ workspaceId: 1, question: 'Tasks per month?', datasetId: null }));
      expect(answers().length).toBe(1);
      expect(box().value).toBe('');
      reply.next(conversationDetail(12, exchange(1, 'Tasks per month?', { withResult: true })));
      reply.complete();
      await settle();
      expect(navigate).toHaveBeenCalledWith(['/ask', 12], { replaceUrl: true });
      expect(reload).toHaveBeenCalled();
      expect(el.querySelector('[data-test="conversation-title"]')!.textContent).toBe('Tasks per month?');
    });

    it('a failed first question can be retried and then starts the conversation', async () => {
      await render();
      api.create.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
      type('Tasks per month?');
      el.querySelector('form.ask')!.dispatchEvent(new Event('submit'));
      await settle();
      expect(answers().length).toBe(1);
      expect(navigate).not.toHaveBeenCalled();
      api.create.and.returnValue(of(conversationDetail(13, exchange(1, 'Tasks per month?'))));
      button('Try again')!.click();
      await settle();
      expect(api.create).toHaveBeenCalledTimes(2);
      expect(navigate).toHaveBeenCalledWith(['/ask', 13], { replaceUrl: true });
      expect(answers().length).toBe(1);
    });

    it('sends the question from Home right away, in its space and dataset', async () => {
      await render({ query: { q: 'Top 10 ID by Rev', send: '1', workspaceId: '2', datasetId: '7' } });
      expect(api.create).toHaveBeenCalledWith(jasmine.objectContaining({ workspaceId: 2, question: 'Top 10 ID by Rev', datasetId: 7 }));
      expect(TestBed.inject(WorkspaceContext).current()).toBe(2);
    });

    it('only fills the box when send is not set', async () => {
      await render({ query: { q: 'Draft question' } });
      expect(box().value).toBe('Draft question');
      expect(api.create).not.toHaveBeenCalled();
    });
  });

  describe('saved conversation', () => {
    it('shows the stored questions and answers with the title and space', async () => {
      await render({ id: '9' });
      expect(api.get).toHaveBeenCalledWith(9);
      expect(el.querySelector('[data-test="conversation-title"]')!.textContent).toBe('Tasks per month?');
      expect(el.textContent).toContain('In Sales');
      expect(answers().length).toBe(2);
      expect(box().placeholder).toBe('Ask a follow-up…');
      expect(el.querySelector('#ask-workspace')).toBeNull();
    });

    it('sends follow-ups to the same conversation', async () => {
      await render({ id: '9' });
      api.ask.and.returnValue(of(conversationDetail(9, [...exchange(1, 'Tasks per month?'), ...exchange(5, 'Only open ones', { withResult: true })])));
      type('Only open ones');
      el.querySelector('form.ask')!.dispatchEvent(new Event('submit'));
      await settle();
      expect(api.ask).toHaveBeenCalledWith(9, 'Only open ones', null);
      expect(answers().length).toBe(3);
      expect(navigate).not.toHaveBeenCalled();
    });

    it('answers a stored clarification by id and index, and shows the choice and the answer', async () => {
      const asked = exchange(1, 'Tasks per process?', { answer: clarificationAnswer() });
      await render({ id: '9', get: of(conversationDetail(9, asked)) });
      expect(el.querySelector('[data-test="ask-clarification"]')!.textContent).toContain('Which join should be used?');
      const option = 'act_ru_task.proc_def_id_ → act_re_procdef.id_';
      api.choose.and.returnValue(of(conversationDetail(9, [...asked, ...choiceExchange(5, 'Tasks per process?', option)])));
      el.querySelector<HTMLButtonElement>('[data-test="ask-clarification-option"]')!.click();
      await settle();
      expect(api.choose).toHaveBeenCalledWith(9, 31, 0);
      expect(api.ask).not.toHaveBeenCalled();
      expect(answers().length).toBe(2);
      expect(el.querySelector('[data-test="ask-clarification-chosen"]')!.textContent).toContain(option);
      expect(el.querySelector('[data-test="ask-choice"]')!.textContent).toContain(option);
      expect(answers()[1].querySelector('.question')!.textContent).toContain('Tasks per process?');
    });

    it('renders a stored history of question, clarification, choice and answer', async () => {
      const option = 'act_ru_task.execution_id_ → act_ru_execution.id_';
      await render({
        id: '9',
        get: of(conversationDetail(9, [...exchange(1, 'Tasks per process?', { answer: clarificationAnswer() }), ...choiceExchange(5, 'Tasks per process?', option)])),
      });
      expect(answers().length).toBe(2);
      expect(el.querySelectorAll('[data-test="ask-clarification-option"]').length).toBe(0);
      expect(el.querySelector('[data-test="ask-clarification-chosen"]')!.textContent).toContain(option);
      expect(answers()[1].querySelector('[data-test="ask-choice"]')!.textContent).toContain(option);
      expect(answers()[1].querySelector('eb-chart')).not.toBeNull();
    });

    it('shows an error with retry when it cannot be loaded', async () => {
      await render({ id: '9', get: throwError(() => new ApiError(404, 'Not found')) });
      expect(el.querySelector('eb-error-state')).not.toBeNull();
      expect(el.querySelector('form.ask')).toBeNull();
    });

    it('renames, archives and deletes', async () => {
      await render({ id: '9' });
      button('Rename')!.click();
      fixture.detectChanges();
      const input = el.querySelector<HTMLInputElement>('#conversation-title')!;
      input.value = '  Owner workload ';
      el.querySelector('form.rename')!.dispatchEvent(new Event('submit'));
      await settle();
      expect(api.update).toHaveBeenCalledWith(9, { title: 'Owner workload' });
      expect(el.querySelector('[data-test="conversation-title"]')!.textContent).toBe('Owner workload');

      button('Archive')!.click();
      await settle();
      expect(api.update).toHaveBeenCalledWith(9, { archived: true });
      expect(navigate).toHaveBeenCalledWith(['/ask']);

      button('Delete')!.click();
      await settle();
      expect(confirm).toHaveBeenCalled();
      expect(api.delete).toHaveBeenCalledWith(9);
      expect(toast.success).toHaveBeenCalledWith('Conversation deleted.');
    });

    it('keeps the conversation when the delete is cancelled', async () => {
      await render({ id: '9' });
      confirm.and.resolveTo(false);
      button('Delete')!.click();
      await settle();
      expect(api.delete).not.toHaveBeenCalled();
    });

    it('New starts another conversation', async () => {
      await render({ id: '9' });
      (el.querySelector('[data-test="new-conversation"]') as HTMLButtonElement).click();
      expect(navigate).toHaveBeenCalledWith(['/ask']);
    });
  });
});
