import { TestBed } from '@angular/core/testing';
import { AiApi } from '@core/api/ai-api.service';
import { ConversationApi } from '@core/api/conversation-api.service';
import { AskResponse, ConversationDetail } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { ApiError } from '@core/http/api-error';
import { Subject, of, throwError } from 'rxjs';
import { AI_RESULT, askAnswer, choiceExchange, clarificationAnswer, conversationDetail, exchange } from '../testing/ai-fixtures';
import { AskSession, MAX_QUESTION } from './ask-session.service';

describe('AskSession', () => {
  let answers: Subject<AskResponse>[];
  let ask: jasmine.Spy;
  let session: AskSession;
  let conversations: jasmine.SpyObj<ConversationApi>;
  let run: jasmine.Spy;

  beforeEach(() => {
    conversations = jasmine.createSpyObj<ConversationApi>('ConversationApi', ['create', 'ask', 'choose']);
    run = jasmine.createSpy('run').and.returnValue(of(AI_RESULT));
    answers = [];
    ask = jasmine.createSpy('ask').and.callFake(() => {
      const s = new Subject<AskResponse>();
      answers.push(s);
      return s;
    });
    TestBed.configureTestingModule({
      providers: [
        { provide: AiApi, useValue: { ask } },
        { provide: ConversationApi, useValue: conversations },
        { provide: QueryApi, useValue: { run } },
      ],
    });
    session = TestBed.inject(AskSession);
  });

  it('asks with run: true and keeps the answer', () => {
    const id = session.ask(5, '  How many tasks?  ', 2);
    expect(ask).toHaveBeenCalledWith({ workspaceId: 5, question: 'How many tasks?', datasetId: 2, run: true });
    expect(session.find(id)?.state).toBe('asking');
    answers[0].next(askAnswer());
    expect(session.find(id)?.state).toBe('done');
    expect(session.find(id)?.answer?.title).toBe('Tasks per month');
  });

  it('caps the question and maps errors to friendly messages', () => {
    const id = session.ask(5, 'x'.repeat(MAX_QUESTION + 20));
    expect(ask.calls.mostRecent().args[0].question.length).toBe(MAX_QUESTION);
    expect(ask.calls.mostRecent().args[0].datasetId).toBeNull();
    answers[0].error(new ApiError(429, 'Too many', { status: 429, detail: 'Too many AI requests' }));
    const turn = session.find(id)!;
    expect(turn.state).toBe('failed');
    expect(turn.error?.message).toContain('too many AI requests');
    expect(turn.error?.retryable).toBeTrue();
  });

  it('retries a failed question, not one still asking', () => {
    const id = session.ask(5, 'q');
    session.retry(id);
    expect(ask).toHaveBeenCalledTimes(1);
    answers[0].error(new ApiError(504, 'slow'));
    session.retry(id);
    expect(ask).toHaveBeenCalledTimes(2);
    expect(session.find(id)?.state).toBe('asking');
    session.retry(999);
  });

  it('clears one workspace only', () => {
    session.ask(5, 'a');
    session.ask(6, 'b');
    session.clear(5);
    expect(session.turns().map((t) => t.workspaceId)).toEqual([6]);
  });
  describe('saved conversations', () => {
    it('loads a stored conversation and runs the stored queries again for the previews', () => {
      const detail = conversationDetail(9, [...exchange(1, 'Tasks per month?'), ...exchange(3, 'And per owner?', { error: 'No dataset fits' })]);
      session.loadConversation(detail);
      const turns = session.turnsOf(9);
      expect(turns.map((t) => [t.question, t.state])).toEqual([
        ['Tasks per month?', 'done'],
        ['And per owner?', 'failed'],
      ]);
      expect(run).toHaveBeenCalledTimes(1);
      expect(turns[0].answer?.result).toEqual(AI_RESULT);
      expect(turns[1].error?.message).toBe('No dataset fits');
      // Loading it again replaces, not duplicates.
      session.loadConversation(detail);
      expect(session.turnsOf(9).length).toBe(2);
    });

    it('starts a conversation with the first question and keeps the answer with its result', async () => {
      const detail: ConversationDetail = conversationDetail(4, exchange(1, 'Tasks per month?', { withResult: true }));
      conversations.create.and.returnValue(of(detail));
      const result = await session.askSaved(null, 1, '  Tasks per month?  ', 3);
      expect(conversations.create).toHaveBeenCalledWith(jasmine.objectContaining({ workspaceId: 1, question: 'Tasks per month?', datasetId: 3 }));
      expect(result).toBe(detail);
      const [turn] = session.turnsOf(4);
      expect(turn.state).toBe('done');
      expect(turn.scopeDatasetId).toBe(3);
      expect(turn.answer?.result).toEqual(AI_RESULT);
    });

    it('sends follow-ups to the conversation; a refusal shows on the turn and resolves to null', async () => {
      conversations.ask.and.returnValue(throwError(() => new ApiError(503, 'Off', { status: 503, detail: 'AI assistant is not configured' })));
      const result = await session.askSaved(4, 1, 'And per owner?');
      expect(conversations.ask).toHaveBeenCalledWith(4, 'And per owner?', null);
      expect(result).toBeNull();
      const [turn] = session.turnsOf(4);
      expect(turn.state).toBe('failed');
    });

    it('retries a failed saved turn in its conversation, and forgets a deleted conversation', async () => {
      conversations.ask.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
      await session.askSaved(4, 1, 'And per owner?');
      const failed = session.turnsOf(4)[0];
      conversations.ask.and.returnValue(of(conversationDetail(4, exchange(1, 'And per owner?'))));
      await session.retrySaved(failed.id);
      expect(conversations.ask).toHaveBeenCalledTimes(2);
      expect(session.turnsOf(4).map((t) => t.state)).toEqual(['done']);
      session.forgetConversation(4);
      expect(session.turnsOf(4)).toEqual([]);
    });

    it('answers a stored clarification by id and index, and retries a failed choice the same way', async () => {
      const asked = exchange(1, 'Tasks per process?', { answer: clarificationAnswer() });
      session.loadConversation(conversationDetail(4, asked));
      const [clarifying] = session.turnsOf(4);
      const option = clarificationAnswer().clarification!.options[1];
      conversations.choose.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
      expect(await session.choose(clarifying.id, 1)).toBeNull();
      expect(conversations.choose).toHaveBeenCalledWith(4, 31, 1);
      expect(session.find(clarifying.id)?.chosen).toBe(option);
      const failed = session.turnsOf(4)[1];
      expect(failed.state).toBe('failed');
      expect(failed.choice).toEqual({ clarificationId: 31, index: 1, option });

      conversations.choose.and.returnValue(of(conversationDetail(4, [...asked, ...choiceExchange(3, 'Tasks per process?', option)])));
      const detail = await session.retrySaved(failed.id);
      expect(detail?.id).toBe(4);
      expect(conversations.choose).toHaveBeenCalledTimes(2);
      expect(conversations.ask).not.toHaveBeenCalled();
      const answered = session.turnsOf(4)[1];
      expect(answered.state).toBe('done');
      expect(answered.question).toBe('Tasks per process?');
      expect(answered.choice?.option).toBe(option);
    });

    it('reads choices from a stored conversation, and ignores choices it cannot send', async () => {
      const option = clarificationAnswer().clarification!.options[0];
      session.loadConversation(conversationDetail(4, [...exchange(1, 'Q?', { answer: clarificationAnswer() }), ...choiceExchange(3, 'Q?', option)]));
      const [clarifying, answer] = session.turnsOf(4);
      expect(clarifying.chosen).toBe(option);
      expect(answer.choice).toEqual({ clarificationId: 31, index: 0, option });
      expect(await session.choose(answer.id, 0)).toBeNull();
      expect(await session.choose(clarifying.id, 7)).toBeNull();
      expect(await session.choose(999, 0)).toBeNull();
      expect(conversations.choose).not.toHaveBeenCalled();
    });

    it('answers a side-panel clarification through Ask with its id', async () => {
      const id = session.ask(5, 'Tasks per process', 2);
      answers[0].next(clarificationAnswer());
      expect(await session.choose(id, 0)).toBeNull();
      expect(ask.calls.mostRecent().args[0]).toEqual({ workspaceId: 5, question: 'Tasks per process', datasetId: 2, run: true, clarificationId: 31, choice: 0 });
      const second = session.turns().at(-1)!;
      expect(second.choice?.option).toBe(clarificationAnswer().clarification!.options[0]);
      answers[1].error(new ApiError(500, 'Boom'));
      session.retry(second.id);
      expect(ask.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ clarificationId: 31, choice: 0 }));
    });

    it('keeps saved turns when the panel history is cleared', async () => {
      conversations.ask.and.returnValue(of(conversationDetail(4, exchange(1, 'Q'))));
      await session.askSaved(4, 1, 'Q');
      session.ask(1, 'Panel question');
      session.clear(1);
      expect(session.turnsOf(4).length).toBe(1);
    });
  });
});
