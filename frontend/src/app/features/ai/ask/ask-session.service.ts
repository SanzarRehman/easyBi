import { Injectable, inject, signal } from '@angular/core';
import { AiErrorView, aiErrorMessage } from '@core/ai/ai-errors';
import { AiApi } from '@core/api/ai-api.service';
import { ConversationApi } from '@core/api/conversation-api.service';
import { AskResponse, ConversationDetail, MessageFeedback, QueryDefinition } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { Observable, firstValueFrom } from 'rxjs';
import { lastReply, turnFrom, turnsFromConversation } from './conversation-turns';

export const MAX_QUESTION = 1000;

export type TurnBusy = 'dataset' | 'save' | 'rerun' | null;

/** The answer to a clarification: which stored clarification, the option's index and its words. */
export interface ClarificationChoice {
  clarificationId: number;
  index: number;
  option: string;
}

/** One question and its answer, kept for the browser session (never saved on the server). */
export interface AskTurn {
  id: number;
  workspaceId: number;
  /** The dataset the question was limited to, if any. */
  scopeDatasetId: number | null;
  question: string;
  state: 'asking' | 'done' | 'failed';
  answer: AskResponse | null;
  error: AiErrorView | null;
  busy: TurnBusy;
  /** Message of a failed follow-up action (save, create dataset, run). */
  actionError: string | null;
  savedReport: { id: number; name: string } | null;
  /** The answer's proposed dataset was saved in this session. */
  createdDataset: boolean;
  /** This turn answers a clarification (its question is the clarified question asked again). */
  choice?: ClarificationChoice | null;
  /** A clarification turn the user answered: the option chosen. */
  chosen?: string | null;
  /** Saved conversation this turn belongs to (null / missing for the in-memory side panel). */
  conversationId?: number | null;
  messageId?: number | null;
  /** The user's rating of a saved answer. */
  feedback?: MessageFeedback | null;
}

/**
 * The Ask history of this browser session, shared by the side panel and the /ask page (so it survives moving
 * between pages). Questions go to POST /api/ai/ask with `run: true`, which also returns the result for the preview
 * when the answer uses an existing dataset.
 */
@Injectable({ providedIn: 'root' })
export class AskSession {
  private readonly api = inject(AiApi);
  private readonly conversations = inject(ConversationApi);
  private readonly queries = inject(QueryApi);
  private nextId = 0;
  readonly turns = signal<readonly AskTurn[]>([]);

  // ---- Saved conversations (the /ask page) ----------------------------------------------------------------------

  /** Replaces the turns of a conversation with its stored messages; re-runs stored answers for the previews. */
  loadConversation(detail: ConversationDetail): void {
    const turns = turnsFromConversation(detail, () => ++this.nextId);
    this.turns.update((list) => [...list.filter((t) => t.conversationId !== detail.id), ...turns]);
    for (const t of turns) this.rerun(t);
  }

  /**
   * Sends a question to a saved conversation (a new one when `conversationId` is null) and resolves to the
   * conversation, or null when the request failed (the turn then shows why).
   */
  async askSaved(
    conversationId: number | null,
    workspaceId: number,
    question: string,
    datasetId: number | null = null,
    choice: ClarificationChoice | null = null,
  ): Promise<ConversationDetail | null> {
    const id = ++this.nextId;
    const text = question.trim().slice(0, MAX_QUESTION);
    const turn: AskTurn = {
      choice,
      id,
      conversationId,
      workspaceId,
      scopeDatasetId: datasetId,
      question: text,
      state: 'asking',
      answer: null,
      error: null,
      busy: null,
      actionError: null,
      savedReport: null,
      createdDataset: false,
    };
    this.turns.update((list) => [...list, turn]);
    const call: Observable<ConversationDetail> =
      conversationId === null
        ? this.conversations.create({ workspaceId, question: text, datasetId, run: true })
        : choice
          ? this.conversations.choose(conversationId, choice.clarificationId, choice.index)
          : this.conversations.ask(conversationId, text, datasetId);
    try {
      const detail = await firstValueFrom(call);
      const last = lastReply(detail);
      const next = last ? turnFrom(detail, last.question, last.reply, id) : { ...turn, conversationId: detail.id, state: 'failed' as const };
      this.patch(id, { ...next, id, scopeDatasetId: datasetId, choice: choice ?? next.choice ?? null });
      return detail;
    } catch (e) {
      this.patch(id, { state: 'failed', error: aiErrorMessage(e) });
      return null;
    }
  }

  /** Retries a failed saved turn as a new question in the same conversation. */
  async retrySaved(turnId: number): Promise<ConversationDetail | null> {
    const turn = this.find(turnId);
    if (!turn || turn.state === 'asking' || turn.conversationId === undefined) return null;
    this.turns.update((list) => list.filter((t) => t.id !== turnId));
    const choice = turn.choice && turn.choice.index >= 0 ? turn.choice : null;
    return this.askSaved(turn.conversationId ?? null, turn.workspaceId, turn.question, turn.scopeDatasetId, choice);
  }

  /**
   * Answers a clarification turn with option `index`: the server asks the clarified question again with that join
   * path (it refers to the stored clarification by id, never to a path sent from here). In a saved conversation the
   * choice and the answer are stored there; resolves to the conversation, or null (side panel, or failure).
   */
  async choose(turnId: number, index: number): Promise<ConversationDetail | null> {
    const turn = this.find(turnId);
    const c = turn?.answer?.clarification;
    const option = c?.options?.[index];
    if (!turn || !c || c.id == null || option === undefined) return null;
    const choice: ClarificationChoice = { clarificationId: c.id, index, option };
    this.patch(turnId, { chosen: option });
    if (turn.conversationId !== undefined) {
      return this.askSaved(turn.conversationId ?? null, turn.workspaceId, turn.question, turn.scopeDatasetId, choice);
    }
    this.ask(turn.workspaceId, turn.question, turn.scopeDatasetId, choice);
    return null;
  }

  turnsOf(conversationId: number): AskTurn[] {
    return this.turns().filter((t) => t.conversationId === conversationId);
  }

  forgetConversation(conversationId: number | null): void {
    this.turns.update((list) => list.filter((t) => t.conversationId !== conversationId));
  }

  /** Stored answers come without a result: run the query again for the chart preview. */
  private rerun(turn: AskTurn): void {
    const a = turn.answer;
    if (!a || a.result || !a.datasetId || !a.query || a.clarification) return;
    this.patch(turn.id, { busy: 'rerun' });
    this.queries.run({ ...a.query, datasetId: a.datasetId } as QueryDefinition).subscribe({
      next: (result) => this.patch(turn.id, { busy: null, answer: { ...a, result } }),
      error: () => this.patch(turn.id, { busy: null }),
    });
  }

  ask(workspaceId: number, question: string, datasetId: number | null = null, choice: ClarificationChoice | null = null): number {
    const id = ++this.nextId;
    const turn: AskTurn = {
      id,
      choice,
      workspaceId,
      scopeDatasetId: datasetId,
      question: question.trim().slice(0, MAX_QUESTION),
      state: 'asking',
      answer: null,
      error: null,
      busy: null,
      actionError: null,
      savedReport: null,
      createdDataset: false,
    };
    this.turns.update((list) => [...list, turn]);
    this.send(turn);
    return id;
  }

  retry(id: number): void {
    const turn = this.find(id);
    if (!turn || turn.state === 'asking') return;
    this.patch(id, { state: 'asking', error: null, answer: null, actionError: null });
    this.send(turn);
  }

  find(id: number): AskTurn | undefined {
    return this.turns().find((t) => t.id === id);
  }

  patch(id: number, patch: Partial<AskTurn>): void {
    this.turns.update((list) => list.map((t) => (t.id === id ? { ...t, ...patch } : t)));
  }

  /** Forgets the side-panel questions asked in one workspace (saved conversations stay). */
  clear(workspaceId: number): void {
    this.turns.update((list) => list.filter((t) => t.workspaceId !== workspaceId || t.conversationId !== undefined));
  }

  private send(turn: AskTurn): void {
    const choice = turn.choice ? { clarificationId: turn.choice.clarificationId, choice: turn.choice.index } : {};
    this.api.ask({ workspaceId: turn.workspaceId, question: turn.question, datasetId: turn.scopeDatasetId, run: true, ...choice }).subscribe({
      next: (answer) => this.patch(turn.id, { state: 'done', answer, error: null }),
      error: (e: unknown) => this.patch(turn.id, { state: 'failed', error: aiErrorMessage(e) }),
    });
  }
}
