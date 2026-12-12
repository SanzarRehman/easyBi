import { AskResponse, ConversationDetail, ConversationMessage } from '@core/api/models';
import { AskTurn } from './ask-session.service';

/**
 * Pairs a conversation's messages into Ask turns (USER question + the ASSISTANT answer that follows). Stored
 * answers carry no result: `result` stays null until the query is run again for the preview.
 */
export function turnsFromConversation(detail: ConversationDetail, nextId: () => number): AskTurn[] {
  const turns: AskTurn[] = [];
  const messages = detail.messages ?? [];
  for (let i = 0; i < messages.length; i++) {
    const m = messages[i];
    if (m.role !== 'USER') continue;
    const reply = messages[i + 1]?.role === 'ASSISTANT' ? messages[i + 1] : null;
    const turn = turnFrom(detail, m, reply, nextId());
    // A choice marks the clarification it answers (the latest choice wins) and knows its option's index.
    const asked = m.clarificationId != null ? turns.find((t) => t.answer?.clarification?.id === m.clarificationId) : undefined;
    if (asked && turn.choice) {
      asked.chosen = turn.choice.option;
      turn.choice = { ...turn.choice, index: asked.answer!.clarification!.options.indexOf(turn.choice.option) };
    }
    turns.push(turn);
  }
  return turns;
}

export function turnFrom(detail: Pick<ConversationDetail, 'id' | 'workspaceId'>, question: ConversationMessage, reply: ConversationMessage | null, id: number): AskTurn {
  const ok = reply?.status === 'SUCCESS' && !!reply.answer;
  return {
    id,
    conversationId: detail.id,
    messageId: reply?.id ?? question.id,
    workspaceId: detail.workspaceId,
    scopeDatasetId: null,
    question: question.question ?? '',
    choice: question.clarificationId != null && question.choice ? { clarificationId: question.clarificationId, index: -1, option: question.choice } : null,
    chosen: null,
    state: ok ? 'done' : reply ? 'failed' : 'asking',
    answer: ok ? answerOf(reply!) : null,
    error: reply && !ok ? { message: reply.error || 'The AI assistant could not answer this question.', retryable: true } : null,
    busy: null,
    actionError: reply?.resultError ? `The query could not run: ${reply.resultError}` : null,
    savedReport: null,
    createdDataset: false,
    feedback: reply?.feedback ?? null,
  };
}

function answerOf(reply: ConversationMessage): AskResponse {
  return { ...(reply.answer as AskResponse), result: reply.result ?? null };
}

/** The newest assistant reply of a conversation (the answer to the question just sent). */
export function lastReply(detail: ConversationDetail): { question: ConversationMessage; reply: ConversationMessage | null } | null {
  const messages = detail.messages ?? [];
  for (let i = messages.length - 1; i >= 0; i--) {
    if (messages[i].role === 'USER') {
      const reply = messages[i + 1]?.role === 'ASSISTANT' ? messages[i + 1] : null;
      return { question: messages[i], reply };
    }
  }
  return null;
}
