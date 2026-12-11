import { TestBed } from '@angular/core/testing';
import { AiApi } from '@core/api/ai-api.service';
import { ConversationApi } from '@core/api/conversation-api.service';
import { AskResponse, ConversationDetail } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { ApiError } from '@core/http/api-error';
import { Subject, of, throwError } from 'rxjs';
import { AI_RESULT, askAnswer, conversationDetail, exchange } from '../testing/ai-fixtures';
import { AskSession, MAX_QUESTION } from './ask-session.service';

describe('AskSession', () => {
  let answers: Subject<AskResponse>[];
  let ask: jasmine.Spy;
  let session: AskSession;
  let conversations: jasmine.SpyObj<ConversationApi>;
  let run: jasmine.Spy;

  beforeEach(() => {
    conversations = jasmine.createSpyObj<ConversationApi>('ConversationApi', ['create', 'ask']);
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

    it('keeps saved turns when the panel history is cleared', async () => {
      conversations.ask.and.returnValue(of(conversationDetail(4, exchange(1, 'Q'))));
      await session.askSaved(4, 1, 'Q');
      session.ask(1, 'Panel question');
      session.clear(1);
      expect(session.turnsOf(4).length).toBe(1);
    });
  });
});
