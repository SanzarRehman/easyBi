import { Page, Route, expect } from '@playwright/test';

/**
 * Helpers of the AI suite. No AI model is used: `/api/ai/*` is answered in the browser with `page.route` (shapes
 * follow the backend contract); everything else goes to the real backend.
 */

export const AI_ON = { enabled: true, provider: 'OPENAI', model: 'test-model', features: ['ASK', 'EXPLAIN', 'TABLE_DESCRIPTIONS'] };

/** Answers GET /api/ai/status with AI on. Call before signing in: the status is loaded once after sign-in. */
export async function mockAiStatus(page: Page, status: object = AI_ON): Promise<void> {
  await page.route('**/api/ai/status', (route) => route.fulfill({ json: status }));
}

/** Answers POST requests to an AI endpoint and records their bodies. */
export async function mockAiPost(page: Page, path: string, reply: (body: unknown) => object): Promise<unknown[]> {
  const bodies: unknown[] = [];
  await page.route(`**${path}`, async (route: Route) => {
    if (route.request().method() !== 'POST') return route.fallback();
    const body = route.request().postDataJSON();
    bodies.push(body);
    await route.fulfill({ json: reply(body) });
  });
  return bodies;
}

async function headers(page: Page): Promise<Record<string, string>> {
  const cookies = await page.context().cookies();
  return { 'X-XSRF-TOKEN': cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '' };
}

/** POST with the signed-in session; returns the JSON body (expects 2xx). */
export async function apiPost<T>(page: Page, path: string, data: unknown): Promise<T> {
  const response = await page.request.post(path, { data, headers: await headers(page) });
  expect(response.ok(), `POST ${path} → ${response.status()} ${await response.text()}`).toBeTruthy();
  const text = await response.text();
  return (text ? JSON.parse(text) : null) as T;
}

export async function apiGet<T>(page: Page, path: string): Promise<T> {
  const response = await page.request.get(path);
  expect(response.ok(), `GET ${path} → ${response.status()}`).toBeTruthy();
  return (await response.json()) as T;
}

/** Catalog id of a table, found through the real catalog search. */
export async function tableId(page: Page, schema: string, name: string): Promise<number> {
  const result = await apiGet<{ tables: { id: number; schema: string; name: string }[] }>(page, `/api/catalog/search?q=${name}&limit=50`);
  const hit = result.tables.find((t) => t.schema === schema && t.name === name);
  expect(hit, `${schema}.${name} in the catalog`).toBeTruthy();
  return hit!.id;
}

/** Tasks per month of creation: the query every mocked answer uses (fields of a dataset over act_ru_task). */
export function monthlyQuery(datasetId: number | null): object {
  return {
    datasetId,
    dimensions: [{ field: 'create_time', timeGrain: 'MONTH' }],
    measures: [{ field: null, aggregation: 'COUNT' }],
    filters: [],
    sort: [{ field: 'create_time', direction: 'ASC' }],
    limit: 100,
  };
}

/** A realistic Ask answer over an existing dataset, with a real query result attached. */
export function askAnswer(title: string, datasetId: number, datasetName: string, result: unknown): object {
  return {
    datasetId,
    datasetName,
    proposedDataset: null,
    query: monthlyQuery(datasetId),
    visual: { type: 'COLUMN', options: {} },
    title,
    explanation: 'Counts runtime tasks by the month they were created.',
    assumptions: ['“Tasks” means rows of act_ru_task.'],
    warnings: ['Months without tasks are not shown.'],
    result,
    repairRounds: 0,
  };
}

/** An Ask answer that needs a new dataset first (no result: the backend cannot run it). */
export function proposedAnswer(title: string, workspaceId: number, datasetName: string, baseTableId: number): object {
  return {
    datasetId: null,
    datasetName: null,
    proposedDataset: {
      workspaceId,
      name: datasetName,
      description: 'Runtime tasks (proposed by AI)',
      tables: [{ alias: 'act_ru_task', tableId: baseTableId }],
      fields: null,
    },
    query: monthlyQuery(null),
    visual: { type: 'COLUMN', options: {} },
    title,
    explanation: 'No dataset covers runtime tasks yet, so a new one over act_ru_task is proposed.',
    assumptions: ['“Tasks” means rows of act_ru_task.'],
    warnings: ['The query was not run because the dataset does not exist yet.'],
    result: null,
    repairRounds: 0,
  };
}

/**
 * Answers the saved-conversation API (`/api/conversations…`) in the browser: the backend would call the AI model,
 * which is off in the test stack. Each question gets `reply(body)` (an AskResponse) as its answer. Returns the
 * bodies of the questions sent (create and follow-ups).
 */
export async function mockConversations(page: Page, reply: (body: unknown) => object, workspaceName = 'e2e space'): Promise<unknown[]> {
  const bodies: unknown[] = [];
  const conversations = new Map<number, Record<string, unknown>>();
  let nextId = 900_000;
  let nextMessage = 1;
  const now = () => new Date().toISOString();
  const exchange = (question: string, answer: Record<string, unknown>) => {
    const { result, ...stored } = answer;
    return [
      { id: nextMessage++, role: 'USER', question, answer: null, status: 'SUCCESS', error: null, createdAt: now() },
      { id: nextMessage++, role: 'ASSISTANT', question: null, answer: stored, status: 'SUCCESS', error: null, createdAt: now(), result: result ?? null },
    ];
  };
  const summary = (c: Record<string, unknown>) => {
    const messages = c['messages'] as { role: string; question: string | null }[];
    return { ...c, messages: undefined, questionCount: messages.filter((m) => m.role === 'USER').length, lastQuestion: messages.at(-2)?.question ?? null };
  };
  await page.route(/\/api\/conversations(\/\d+)?(\/messages)?(\?.*)?$/, async (route: Route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    const idMatch = path.match(/\/api\/conversations\/(\d+)/);
    const id = idMatch ? Number(idMatch[1]) : null;
    if (request.method() === 'GET' && id === null) {
      const items = [...conversations.values()].reverse().map(summary);
      return route.fulfill({ json: { items, page: 0, size: 30, total: items.length } });
    }
    if (request.method() === 'GET' && id !== null) {
      const c = conversations.get(id);
      return c ? route.fulfill({ json: c }) : route.fulfill({ status: 404, json: { detail: 'Conversation not found' } });
    }
    if (request.method() === 'POST') {
      const body = request.postDataJSON() as { question: string; workspaceId?: number };
      bodies.push(body);
      const answer = reply(body) as Record<string, unknown>;
      if (id === null) {
        const c = {
          id: nextId++,
          title: body.question.slice(0, 80),
          titleCustom: false,
          workspaceId: body.workspaceId,
          workspaceName,
          archived: false,
          favorite: false,
          createdAt: now(),
          updatedAt: now(),
          messages: exchange(body.question, answer),
        };
        conversations.set(c.id, c);
        return route.fulfill({ status: 201, json: c });
      }
      const c = conversations.get(id)!;
      c['messages'] = [...(c['messages'] as unknown[]), ...exchange(body.question, answer)];
      c['updatedAt'] = now();
      return route.fulfill({ json: c });
    }
    return route.fallback();
  });
  return bodies;
}
