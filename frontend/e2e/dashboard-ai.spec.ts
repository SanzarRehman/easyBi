import { Route, expect, test } from '@playwright/test';
import { ADMIN, signIn } from './support';
import { Created, cleanUp } from './analytics-support';
import { AI_ON, apiPost, mockAiPost, mockAiStatus } from './ai-support';

/**
 * "Create with AI" on the Dashboards page. No AI model is used: the plan and the build job under
 * `/api/ai/dashboards` are answered in the browser (shapes follow the backend contract); the workspace and the
 * dashboard the build "made" are real and removed again in afterAll.
 */
const stamp = Date.now();
const names = { workspace: `e2e-dai-${stamp}`, dashboard: `e2e-dai-board-${stamp}` };
const created: Created = { dashboards: [], reports: [], datasets: [], workspaces: [] };
const setup = { workspaceId: 0, dashboardId: 0 };

test.describe.configure({ mode: 'serial' });

test.beforeAll(async ({ browser }) => {
  const page = await browser.newPage();
  try {
    await signIn(page, ADMIN);
    setup.workspaceId = (await apiPost<{ id: number }>(page, '/api/workspaces', { name: names.workspace, description: null })).id;
    created.workspaces.push(setup.workspaceId);
    setup.dashboardId = (await apiPost<{ id: number }>(page, '/api/dashboards', { workspaceId: setup.workspaceId, name: names.dashboard, description: null, layout: null, filters: null, note: null })).id;
    created.dashboards.push(setup.dashboardId);
  } finally {
    await page.close();
  }
});

test.afterAll(async ({ browser }) => {
  const page = await browser.newPage();
  try {
    await signIn(page, ADMIN);
    await cleanUp(page, created);
  } finally {
    await page.close();
  }
});

function chart(ordinal: number, question: string, status: string, extra: object = {}): object {
  return {
    ordinal,
    question,
    visual: 'COLUMN',
    size: 'MEDIUM',
    status,
    reason: null,
    title: null,
    reportId: null,
    reportName: null,
    datasetId: null,
    datasetName: null,
    datasetOutcome: null,
    tileVisual: null,
    tokens: null,
    millis: null,
    ...extra,
  };
}

function build(status: string, charts: object[], extra: object = {}): object {
  return {
    id: 501,
    workspaceId: setup.workspaceId,
    status,
    name: names.dashboard,
    description: 'Built in the e2e suite',
    dashboardId: null,
    total: charts.length,
    processed: 0,
    tokensUsed: 0,
    tokenBudget: 400000,
    maxSeconds: 900,
    stopReason: null,
    triggeredBy: ADMIN,
    startedAt: new Date().toISOString(),
    finishedAt: null,
    lastError: null,
    charts,
    ...extra,
  };
}

test('create with AI → review the plan → follow the build → open the dashboard', async ({ page }) => {
  await mockAiStatus(page, AI_ON);
  const plans = await mockAiPost(page, '/api/ai/dashboards/plan', () => ({
    title: names.dashboard,
    description: 'Built in the e2e suite',
    charts: [
      { question: 'How many tasks are open?', visual: 'KPI', size: 'SMALL' },
      { question: 'Tasks created per month', visual: 'LINE', size: 'MEDIUM' },
      { question: 'Tasks by assignee', visual: 'BAR', size: 'MEDIUM' },
      { question: 'Oldest open tasks', visual: 'TABLE', size: 'LARGE' },
    ],
    warnings: [],
    repairRounds: 0,
  }));
  const starts = await mockAiPost(page, '/api/ai/dashboards/builds', (body) => {
    const charts = (body as { charts: { question: string }[] }).charts;
    return build('RUNNING', charts.map((c, i) => chart(i, c.question, 'QUEUED')));
  });
  // The first poll sees the build running, the next ones see it finished with one failed chart.
  let polls = 0;
  await page.route('**/api/ai/dashboards/builds/501', async (route: Route) => {
    polls++;
    const done = polls > 1;
    await route.fulfill({
      json: build(
        done ? 'PARTIAL' : 'RUNNING',
        [
          chart(0, 'How many tasks are open?', 'DONE', { title: 'Open tasks' }),
          chart(1, 'Tasks created per month', done ? 'DONE' : 'RUNNING'),
          chart(2, 'Oldest open tasks', done ? 'FAILED' : 'QUEUED', done ? { reason: 'No answer: no dataset fits this question' } : {}),
        ],
        done ? { processed: 3, dashboardId: setup.dashboardId, finishedAt: new Date().toISOString() } : { processed: 1 },
      ),
    });
  });

  await signIn(page, ADMIN, '/dashboards');
  await page.getByRole('link', { name: 'Create with AI' }).click();
  await expect(page).toHaveURL(/\/dashboards\/ai/);

  await page.locator('#dai-workspace').selectOption({ label: names.workspace });
  await page.getByLabel('What should the dashboard show?').fill('Task overview for team leads');
  await page.getByRole('button', { name: 'Plan dashboard' }).click();
  expect(plans[0]).toEqual({ workspaceId: setup.workspaceId, request: 'Task overview for team leads' });

  // Review: four charts; remove "Tasks by assignee" and build the other three.
  await expect(page.locator('[data-test="dai-chart"]')).toHaveCount(4);
  await expect(page.getByLabel('Dashboard name')).toHaveValue(names.dashboard);
  await page.getByRole('button', { name: 'Remove chart 3' }).click();
  await expect(page.locator('[data-test="dai-chart"]')).toHaveCount(3);
  await page.getByRole('button', { name: 'Build dashboard' }).click();
  expect((starts[0] as { charts: unknown[] }).charts).toEqual([
    { question: 'How many tasks are open?', visual: 'KPI', size: 'SMALL' },
    { question: 'Tasks created per month', visual: 'LINE', size: 'MEDIUM' },
    { question: 'Oldest open tasks', visual: 'TABLE', size: 'LARGE' },
  ]);

  // Progress chart by chart, then the result with the failed chart and its reason.
  const progress = page.locator('[data-test="dai-progress"]');
  await expect(progress).toContainText('Partly built', { timeout: 15000 });
  await expect(progress).toContainText('No answer: no dataset fits this question');
  await expect(page.getByRole('button', { name: 'Retry' })).toBeVisible();

  await page.getByRole('link', { name: 'Open dashboard' }).click();
  await expect(page).toHaveURL(new RegExp(`/dashboards/${setup.dashboardId}$`));
  await expect(page.getByRole('heading', { name: names.dashboard })).toBeVisible();
});
