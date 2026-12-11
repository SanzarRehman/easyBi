import { Page, Route, expect } from '@playwright/test';

/**
 * Helpers of the data sources suite. Mocked tests answer `/api/connections/*` writes (and the connection reads they
 * need) in the browser with `page.route`, shaped like the backend contract; the connector types and everything else
 * come from the real backend. Real-backend tests create connections named "E2E …" and delete them afterwards.
 */

export const E2E_PREFIX = 'E2E ';

async function headers(page: Page): Promise<Record<string, string>> {
  const cookies = await page.context().cookies();
  return { 'X-XSRF-TOKEN': cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '' };
}

interface ConnectionRow {
  id: number;
  name: string;
  key: string;
}

/** Deletes every connection this suite created (name starts with "E2E "), with force. */
export async function deleteE2eConnections(page: Page): Promise<void> {
  const response = await page.request.get('/api/connections');
  if (!response.ok()) return;
  const list = (await response.json()) as ConnectionRow[];
  for (const c of list.filter((x) => x.name.startsWith(E2E_PREFIX))) {
    const deleted = await page.request.delete(`/api/connections/${c.id}?force=true`, { headers: await headers(page) });
    expect([204, 404]).toContain(deleted.status());
  }
}

/** A connection view as GET /api/connections/{id} returns it. */
export function connectionView(patch: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 901,
    key: 'e2e_sales',
    name: 'E2E Sales',
    type: 'POSTGRESQL',
    typeDisplayName: 'PostgreSQL',
    category: 'DATABASE',
    capabilities: ['LIVE_QUERY'],
    status: 'ACTIVE',
    origin: 'API',
    editable: true,
    config: { host: 'db.example.com', port: 5432, database: 'sales', username: 'bi_reader', sslMode: 'prefer' },
    secretsSet: { password: true },
    tableCount: 0,
    datasetCount: 0,
    lastScan: null,
    lastTestedAt: null,
    lastTestOk: null,
    lastError: null,
    createdBy: 'bi.admin',
    createdAt: '2026-12-11T08:00:00Z',
    updatedBy: 'bi.admin',
    updatedAt: '2026-12-11T08:00:00Z',
    ...patch,
  };
}

export const CSV_PREVIEW = {
  columns: [
    { name: 'region', sourceName: 'Region', type: 'TEXT', format: null, nullable: false },
    { name: 'amount', sourceName: 'Amount', type: 'NUMBER', format: null, nullable: true },
    { name: 'booked_on', sourceName: 'Booked on', type: 'DATE', format: 'yyyy-MM-dd', nullable: true },
  ],
  rows: [
    ['North', '12.5', '2026-02-01'],
    ['South', '7', '2026-02-02'],
  ],
  detected: { delimiter: ',', encoding: 'UTF-8' },
};

export function importRun(patch: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: 31,
    connectionId: 902,
    tableName: 'budget_2026',
    trigger: 'UPLOAD',
    status: 'RUNNING',
    rowsLoaded: null,
    millis: null,
    error: null,
    startedBy: 'bi.admin',
    startedAt: '2026-12-11T08:00:00Z',
    finishedAt: null,
    ...patch,
  };
}

/** Records the JSON bodies of requests matching `method` + `pattern` and answers them with `reply`. */
export async function mockJson(
  page: Page,
  method: string,
  pattern: string | RegExp,
  reply: (body: unknown, route: Route) => { status?: number; json?: unknown },
): Promise<unknown[]> {
  const bodies: unknown[] = [];
  await page.route(pattern, async (route) => {
    if (route.request().method() !== method) return route.fallback();
    let body: unknown = null;
    try {
      body = route.request().postDataJSON();
    } catch {
      body = route.request().postData();
    }
    bodies.push(body);
    const { status = 200, json } = reply(body, route);
    if (status === 204) return route.fulfill({ status });
    return route.fulfill({ status, json });
  });
  return bodies;
}

/** A small CSV file for upload inputs. */
export function csvFile(name: string, text: string): { name: string; mimeType: string; buffer: Buffer } {
  return { name, mimeType: 'text/csv', buffer: Buffer.from(text, 'utf-8') };
}
