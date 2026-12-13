import { APIRequestContext, Page, Request, expect, test } from '@playwright/test';
import { ADMIN, signIn } from './support';
import { Created, cleanUp } from './analytics-support';

/**
 * Power BI-style interactions against the live stack, as the admin: a dashboard with a "tasks by <text field>" tile
 * and a "tasks per year" tile over bpa_final_1.act_ru_task.
 * - cross-filtering: a value chosen on one tile filters the other (run request `crossFilters`), shows a chip, Esc clears;
 * - drill: next level / drill up on the yearly tile (run request `drills`), drill down into one year, and the same in
 *   the report viewer (`drill` on POST /api/reports/{id}/run);
 * - details: "Show details" lists the rows behind a point (POST /api/reports/{id}/details).
 * Canvas bars cannot be targeted reliably, so points are chosen through the keyboard-accessible "Data points" table,
 * which offers the same actions as clicking or right-clicking a bar. Setup goes through the API; everything is named
 * `e2e-…` in its own workspace and removed in afterAll.
 */
const stamp = Date.now();
const created: Created = { dashboards: [], reports: [], datasets: [], workspaces: [] };

test.describe.configure({ mode: 'serial' });

test.afterAll(async ({ browser }) => {
  const page = await browser.newPage();
  try {
    await signIn(page, ADMIN);
    await cleanUp(page, created);
  } finally {
    await page.close();
  }
});

async function headers(page: Page): Promise<Record<string, string>> {
  const cookies = await page.context().cookies();
  return { 'X-XSRF-TOKEN': cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '' };
}

async function post<T>(request: APIRequestContext, page: Page, path: string, body: unknown): Promise<T> {
  const response = await request.post(path, { data: body, headers: await headers(page) });
  expect(response.status(), `POST ${path}`).toBeLessThan(300);
  const text = await response.text();
  return (text ? JSON.parse(text) : null) as T;
}

/** The next dashboard run whose request passes `match`. */
function dashboardRun(page: Page, id: number, match: (body: Record<string, unknown>) => boolean): Promise<Request> {
  return page.waitForRequest((r) => r.method() === 'POST' && new URL(r.url()).pathname === `/api/dashboards/${id}/run` && match(r.postDataJSON() as Record<string, unknown>));
}

interface Setup {
  dashboardId: number;
  yearlyReportId: number;
  textLabel: string;
}

let setup: Setup | null = null;

async function createBoard(page: Page): Promise<Setup> {
  const request = page.request;
  const workspace = await post<{ id: number }>(request, page, '/api/workspaces', { name: `e2e-interactions-${stamp}` });
  created.workspaces.push(workspace.id);
  const search = await (await request.get('/api/catalog/search?q=act_ru_task&limit=30')).json();
  const table = (search.tables as { id: number; schema: string; name: string }[]).find((t) => t.schema === 'bpa_final_1' && t.name === 'act_ru_task');
  expect(table, 'bpa_final_1.act_ru_task in the catalog').toBeTruthy();
  const dataset = await post<{ id: number }>(request, page, '/api/datasets', {
    workspaceId: workspace.id,
    name: `e2e-interactions-tasks-${stamp}`,
    tables: [{ tableId: table!.id }],
  });
  created.datasets.push(dataset.id);
  const detail = await (await request.get(`/api/datasets/${dataset.id}`)).json();
  const fields = detail.fields as { name: string; label: string; dataType: string; access: string }[];
  const date = fields.find((f) => f.name === 'create_time') ?? fields.find((f) => f.dataType === 'TIMESTAMP' || f.dataType === 'DATE');
  const text = fields.find((f) => f.name === 'task_def_key') ?? fields.find((f) => f.dataType === 'TEXT' && f.access === 'VISIBLE');
  expect(date && text, 'a date and a text field').toBeTruthy();

  const report = (name: string, dimension: Record<string, unknown>) => ({
    workspaceId: workspace.id,
    name,
    datasetId: dataset.id,
    visual: { type: 'COLUMN', options: { v: 1, wells: { category: [dimension], series: [], values: [{ field: null, aggregation: 'COUNT' }], lineValues: [] } } },
    query: { dimensions: [dimension], measures: [{ aggregation: 'COUNT' }], filters: [], sort: [], limit: 50 },
  });
  const byText = await post<{ id: number }>(request, page, '/api/reports', report(`e2e-interactions-by-text-${stamp}`, { field: text!.name }));
  created.reports.push(byText.id);
  const yearly = await post<{ id: number }>(request, page, '/api/reports', report(`e2e-interactions-yearly-${stamp}`, { field: date!.name, timeGrain: 'YEAR' }));
  created.reports.push(yearly.id);
  const dashboard = await post<{ id: number }>(request, page, '/api/dashboards', {
    workspaceId: workspace.id,
    name: `e2e-interactions-board-${stamp}`,
    layout: {
      tiles: [
        { id: 'text', type: 'REPORT', reportId: byText.id, x: 0, y: 0, w: 6, h: 6, titleOverride: 'By text' },
        { id: 'yearly', type: 'REPORT', reportId: yearly.id, x: 6, y: 0, w: 6, h: 6, titleOverride: 'Per year' },
      ],
    },
    filters: [],
  });
  created.dashboards.push(dashboard.id);
  return { dashboardId: dashboard.id, yearlyReportId: yearly.id, textLabel: text!.label };
}

/** Opens a tile's "Data points" table and the point menu of its first value. */
async function firstPointMenu(page: Page, tileTitle: string): Promise<void> {
  const tile = page.locator('eb-dashboard-tile', { has: page.getByRole('heading', { name: tileTitle }) });
  await tile.getByRole('button', { name: `Actions for ${tileTitle}` }).click();
  await page.getByRole('menuitem', { name: /Data points/ }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByRole('heading', { name: new RegExp(`Data points: ${tileTitle}`) })).toBeVisible();
  await dialog.locator('.cell-btn').first().click();
  await expect(dialog.locator('[data-test="point-menu"]')).toBeVisible();
}

test('admin: cross-filter another tile from a data point, then clear it with Esc', async ({ page }) => {
  await signIn(page, ADMIN);
  setup = await createBoard(page);
  await page.goto(`/dashboards/${setup.dashboardId}`);
  await expect(page.locator('eb-dashboard-tile')).toHaveCount(2);
  await expect(page.locator('eb-dashboard-tile canvas').first()).toBeVisible();

  const selected = dashboardRun(page, setup.dashboardId, (b) => Array.isArray(b['crossFilters']));
  await firstPointMenu(page, 'By text');
  await page.getByRole('menuitem', { name: 'Filter other tiles' }).click();
  const body = (await selected).postDataJSON() as { crossFilters: { sourceTileId: string; filters: { operator: string }[] }[] };
  expect(body.crossFilters[0].sourceTileId).toBe('text');
  expect(body.crossFilters[0].filters[0].operator).toMatch(/IN|IS_NULL/);
  const chip = page.locator('[data-test="selection-chip"]');
  await expect(chip).toContainText(`${setup.textLabel}:`);

  const cleared = dashboardRun(page, setup.dashboardId, (b) => !('crossFilters' in b));
  await page.locator('h1').click();
  await page.keyboard.press('Escape');
  await cleared;
  await expect(chip).toHaveCount(0);
});

test('admin: drill the yearly tile to the next level, into a year and back up', async ({ page }) => {
  test.skip(!setup, 'needs the dashboard of the previous test');
  await signIn(page, ADMIN);
  await page.goto(`/dashboards/${setup!.dashboardId}`);
  const tile = page.locator('eb-dashboard-tile', { has: page.getByRole('heading', { name: 'Per year' }) });
  const toolbar = tile.locator('[data-test="drill-toolbar"]');
  await expect(toolbar).toBeVisible();
  await expect(page.locator('eb-dashboard-tile', { has: page.getByRole('heading', { name: 'By text' }) }).locator('[data-test="drill-toolbar"]')).toHaveCount(0);

  const quarters = dashboardRun(page, setup!.dashboardId, (b) => JSON.stringify(b['drills'] ?? null).includes('"QUARTER"'));
  await toolbar.getByRole('button', { name: 'Go to the next level' }).click();
  await quarters;
  await expect(tile.locator('[data-test="drill-trail"]')).toContainText('by quarter');

  const back = dashboardRun(page, setup!.dashboardId, (b) => !('drills' in b));
  await toolbar.getByRole('button', { name: 'Drill up' }).click();
  await back;
  await expect(tile.locator('[data-test="drill-trail"]')).toHaveCount(0);

  const intoYear = dashboardRun(page, setup!.dashboardId, (b) => JSON.stringify(b['drills'] ?? null).includes('"GTE"'));
  await firstPointMenu(page, 'Per year');
  await page.getByRole('menuitem', { name: 'Drill down' }).click();
  await intoYear;
  await expect(tile.locator('[data-test="drill-trail"]')).toContainText(/\d{4} › by quarter/);
});

test('admin: show the rows behind a data point', async ({ page }) => {
  test.skip(!setup, 'needs the dashboard of the first test');
  await signIn(page, ADMIN);
  await page.goto(`/dashboards/${setup!.dashboardId}`);
  await expect(page.locator('eb-dashboard-tile canvas').first()).toBeVisible();
  const details = page.waitForResponse((r) => r.request().method() === 'POST' && /\/api\/reports\/\d+\/details$/.test(new URL(r.url()).pathname));
  await firstPointMenu(page, 'By text');
  await page.getByRole('menuitem', { name: 'Show details' }).click();
  expect((await details).status()).toBe(200);
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByRole('heading', { name: /^Details: / })).toBeVisible();
  await expect(dialog.locator('table tbody tr').first()).toBeVisible();
  await expect(dialog.locator('[data-test="details-notes"]')).toContainText('Identical rows are shown once.');
  await dialog.getByRole('button', { name: 'Close', exact: true }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
});

test('admin: drill in the report viewer', async ({ page }) => {
  test.skip(!setup, 'needs the reports of the first test');
  await signIn(page, ADMIN);
  await page.goto(`/reports/${setup!.yearlyReportId}`);
  const toolbar = page.locator('[data-test="drill-toolbar"]');
  await expect(toolbar).toBeVisible();
  const drilled = page.waitForRequest(
    (r) => r.method() === 'POST' && new URL(r.url()).pathname === `/api/reports/${setup!.yearlyReportId}/run` && JSON.stringify(r.postDataJSON()).includes('"drill"'),
  );
  await toolbar.getByRole('button', { name: 'Go to the next level' }).click();
  expect(((await drilled).postDataJSON() as { drill: { timeGrain: string } }).drill.timeGrain).toBe('QUARTER');
  await expect(page.locator('[data-test="drill-trail"]')).toContainText('by quarter');
  await toolbar.getByRole('button', { name: 'Drill up' }).click();
  await expect(page.locator('[data-test="drill-trail"]')).toHaveCount(0);
});
