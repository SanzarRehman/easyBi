import { Page, expect, test } from '@playwright/test';
import { ADMIN, signIn } from './support';
import { Created, cleanUp } from './analytics-support';
import { apiGet, apiPost, askAnswer, mockAiPost, mockAiStatus, monthlyQuery, proposedAnswer, tableId, mockConversations } from './ai-support';

/**
 * AI flows. The AI is never real: `/api/ai/*` is mocked in the browser (see ai-support.ts); workspaces, datasets,
 * queries and reports are real and named `e2e-…`, removed again in afterAll. The last test runs against the real
 * backend, where AI is disabled.
 */
const stamp = Date.now();
const names = {
  workspace: `e2e-ai-${stamp}`,
  dataset: `e2e-ai-tasks-${stamp}`,
  proposed: `e2e-ai-proposed-${stamp}`,
  report: `e2e-ai-tasks-by-month-${stamp}`,
  report2: `e2e-ai-proposed-report-${stamp}`,
};
const created: Created = { dashboards: [], reports: [], datasets: [], workspaces: [] };
const setup = { workspaceId: 0, datasetId: 0, baseTableId: 0, result: null as unknown };

test.describe.configure({ mode: 'serial' });

test.beforeAll(async ({ browser }) => {
  const page = await browser.newPage();
  try {
    await signIn(page, ADMIN);
    setup.workspaceId = (await apiPost<{ id: number }>(page, '/api/workspaces', { name: names.workspace, description: null })).id;
    created.workspaces.push(setup.workspaceId);
    setup.baseTableId = await tableId(page, 'bpa_final_1', 'act_ru_task');
    setup.datasetId = (
      await apiPost<{ id: number }>(page, '/api/datasets', {
        workspaceId: setup.workspaceId,
        name: names.dataset,
        description: null,
        tables: [{ alias: 'act_ru_task', tableId: setup.baseTableId }],
        fields: null,
      })
    ).id;
    created.datasets.push(setup.datasetId);
    await apiPost(page, `/api/datasets/${setup.datasetId}/publish`, null);
    // A real result, so the mocked answer previews what the backend would have run.
    setup.result = await apiPost(page, '/api/query', monthlyQuery(setup.datasetId));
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

function idFrom(url: string, pattern: RegExp): number {
  const match = url.match(pattern);
  expect(match, `id in ${url}`).not.toBeNull();
  return Number(match![1]);
}

async function askOnPage(page: Page, question: string): Promise<void> {
  await page.goto('/ask');
  await expect(page.getByRole('heading', { level: 1 })).toContainText('Ask');
  await page.locator('#ask-workspace').selectOption({ label: names.workspace });
  await page.locator('#ask-question').fill(question);
  await page.locator('#ask-question').press('Enter');
  // The first question starts a saved conversation, which gets its own address.
  await expect(page).toHaveURL(/\/ask\/\d+$/);
}

test('ask → open in designer → save', async ({ page }) => {
  await mockAiStatus(page);
  const asked = await mockConversations(page, () => askAnswer(names.report, setup.datasetId, names.dataset, setup.result), names.workspace);
  await signIn(page, ADMIN);
  await expect(page.locator('[data-test="topbar-ask"]')).toBeVisible();

  await askOnPage(page, 'How many tasks were created per month?');
  const answer = page.getByRole('article', { name: names.report });
  await expect(answer).toBeVisible();
  await expect(answer.getByText('AI-generated draft')).toBeVisible();
  await expect(answer.getByText('Counts runtime tasks by the month')).toBeVisible();
  await expect(answer.getByText('Months without tasks are not shown.')).toBeVisible();
  await expect(answer.locator('eb-chart [role="img"]')).toBeVisible();
  expect(asked[0]).toEqual(expect.objectContaining({ workspaceId: setup.workspaceId, question: 'How many tasks were created per month?', run: true }));

  // Opening in the designer saves nothing: it is an unsaved draft there.
  await answer.getByRole('button', { name: 'Open in designer' }).click();
  await expect(page).toHaveURL(new RegExp(`/reports/new\\?datasetId=${setup.datasetId}&aiDraft=`));
  await expect(page.locator('[data-test="ai-draft-banner"]')).toBeVisible();
  await expect(page.locator('#report-name')).toHaveValue(names.report);
  await expect(page.locator('[data-test="unsaved"]')).toBeVisible();
  await expect(page.locator('#eb-well-category')).toContainText('Create Time');
  await expect(page.locator('eb-chart [role="img"]')).toBeVisible();

  await page.getByRole('button', { name: 'Save', exact: true }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.locator('#save-name')).toHaveValue(names.report);
  await dialog.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page).toHaveURL(/\/reports\/\d+\/edit$/);
  created.reports.push(idFrom(page.url(), /\/reports\/(\d+)\/edit$/));
  await expect(page.locator('[data-test="ai-draft-banner"]')).toHaveCount(0);
  const saved = await apiGet<{ version: { name: string; datasetId: number; note: string } }>(page, `/api/reports/${created.reports[0]}`);
  expect(saved.version).toEqual(expect.objectContaining({ name: names.report, datasetId: setup.datasetId }));
});

test('ask with a proposed dataset → save dataset and report in one step', async ({ page }) => {
  await mockAiStatus(page);
  await mockConversations(page, () => proposedAnswer(names.report2, setup.workspaceId, names.proposed, setup.baseTableId), names.workspace);
  await signIn(page, ADMIN);

  await askOnPage(page, 'Tasks per month across all processes?');
  const answer = page.getByRole('article', { name: names.report2 });
  await expect(answer.getByText(`New dataset proposed: ${names.proposed}`)).toBeVisible();
  await expect(answer.getByText('Save the report to create the dataset and see a preview.')).toBeVisible();
  await expect(answer.getByRole('button', { name: 'Open in designer' })).toHaveCount(0);
  await expect(answer.getByRole('button', { name: /Create dataset/ })).toHaveCount(0);

  // One dialog, one request: the real backend creates the draft dataset and the report together.
  await answer.getByRole('button', { name: /Save report/ }).click();
  const dialog = page.getByRole('dialog', { name: 'Save report' });
  await expect(dialog.locator('#sad-report')).toHaveValue(names.report2);
  await expect(dialog.locator('#sad-dataset')).toHaveValue(names.proposed);
  await expect(dialog.locator('#sad-workspace')).toHaveValue(String(setup.workspaceId));
  const saving = page.waitForResponse((r) => r.url().endsWith('/api/ai/ask/save') && r.request().method() === 'POST');
  await dialog.getByRole('button', { name: 'Save dataset and report' }).click();
  const response = await saving;
  expect(response.status()).toBe(201);
  const body = (await response.json()) as { reportId: number; datasetId: number; dataset: string };
  expect(body.dataset).toBe('CREATED');
  created.reports.push(body.reportId);
  created.datasets.push(body.datasetId);
  await expect(dialog).toHaveCount(0);

  // The preview runs on the new dataset: real now, and the "not run" warning is gone.
  await expect(answer.getByText(`New dataset: ${names.proposed}`)).toBeVisible();
  await expect(answer.locator('eb-chart [role="img"]')).toBeVisible();
  await expect(answer.getByText('The query was not run')).toHaveCount(0);
  await expect(answer.locator('[data-test="ask-saved-link"]')).toContainText(names.report2);
  const saved = await apiGet<{ version: { datasetId: number; note: string } }>(page, `/api/reports/${body.reportId}`);
  expect(saved.version).toEqual(expect.objectContaining({ datasetId: body.datasetId, note: 'Created from an AI answer' }));
  const dataset = await apiGet<{ name: string; status: string }>(page, `/api/datasets/${body.datasetId}`);
  expect(dataset).toEqual(expect.objectContaining({ name: names.proposed, status: 'DRAFT' }));
});

test('explain a report', async ({ page }) => {
  test.skip(!created.reports.length, 'needs the report of the first test');
  await mockAiStatus(page);
  const explained = await mockAiPost(page, '/api/ai/explain', () => ({
    summary: 'Task creation is steady from month to month.',
    highlights: ['The busiest month had the most new tasks.'],
    caveats: ['Only months with tasks are listed.'],
    rowCount: 12,
    rowsSent: 12,
    dataSent: true,
  }));
  await signIn(page, ADMIN);
  await page.goto(`/reports/${created.reports[0]}`);

  const button = page.locator('[data-test="ai-explain"]');
  await button.click();
  const panel = page.getByRole('complementary', { name: 'Explain with AI' });
  await expect(panel).toBeVisible();
  await expect(panel.locator('[data-test="explain-summary"]')).toHaveText('Task creation is steady from month to month.');
  await expect(panel.getByText('The busiest month had the most new tasks.')).toBeVisible();
  await expect(panel.getByText('Only months with tasks are listed.')).toBeVisible();
  await expect(panel.locator('[data-test="explain-sent"]')).toContainText('12');
  expect(explained[0]).toEqual(expect.objectContaining({ reportId: created.reports[0] }));

  // Keyboard: a follow-up question, then Escape closes and focus returns to the Explain button.
  await panel.locator('#explain-question').fill('Which month stands out?');
  await panel.locator('#explain-question').press('Enter');
  await expect.poll(() => explained.length).toBe(2);
  expect(explained[1]).toEqual(expect.objectContaining({ reportId: created.reports[0], question: 'Which month stands out?' }));
  await page.keyboard.press('Escape');
  await expect(panel).toHaveCount(0);
  await expect(button).toBeFocused();
});

test('review AI descriptions: approve and reject', async ({ page }) => {
  const id = setup.baseTableId;
  let view = {
    tableId: id,
    schemaId: 1,
    schema: 'bpa_final_1',
    table: 'act_ru_task',
    objectType: 'TABLE',
    comment: null,
    aiDescription: 'Open user tasks of running process instances.',
    aiStatus: 'SUGGESTED',
    aiModel: 'test-model',
    generatedAt: '2026-12-10T09:00:00Z',
    reviewedBy: null,
    reviewedAt: null,
    columns: [
      { name: 'id_', dataType: 'varchar', comment: null, aiDescription: 'Task id.', aiStatus: 'SUGGESTED' },
      { name: 'name_', dataType: 'varchar', comment: null, aiDescription: 'Wrong guess.', aiStatus: 'SUGGESTED' },
    ],
  };
  const reviews: { status: string | null; description?: string; columns: { name: string; status: string; description?: string }[] }[] = [];
  const pending = () => view.aiStatus === 'SUGGESTED' || view.columns.some((c) => c.aiStatus === 'SUGGESTED');
  await mockAiStatus(page);
  await page.route(/\/api\/ai\/descriptions\//, async (route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    if (path.endsWith('/jobs')) return route.fulfill({ json: [] });
    if (path.endsWith('/tables')) {
      const items = pending()
        ? [{ id, schema: view.schema, name: view.table, objectType: 'TABLE', comment: null, aiDescription: view.aiDescription, rowEstimate: 100, columnCount: 2, schemaId: 1, aiStatus: view.aiStatus }]
        : [];
      return route.fulfill({ json: { items, page: 0, size: 25, total: items.length } });
    }
    if (path.endsWith(`/tables/${id}/review`)) {
      const body = request.postDataJSON();
      reviews.push(body);
      view = {
        ...view,
        aiStatus: body.status ?? view.aiStatus,
        aiDescription: body.description ?? view.aiDescription,
        columns: view.columns.map((c) => {
          const r = body.columns.find((x: { name: string }) => x.name === c.name);
          return r ? { ...c, aiStatus: r.status, aiDescription: r.description ?? c.aiDescription } : c;
        }),
      };
      return route.fulfill({ json: view });
    }
    if (path.endsWith(`/tables/${id}`)) return route.fulfill({ json: view });
    return route.fallback();
  });
  await signIn(page, ADMIN);
  await page.goto('/admin/ai-descriptions');
  await expect(page.locator('[data-test="ai-off-hint"]')).toHaveCount(0);
  await expect(page.getByText('Nothing to review')).toHaveCount(0);

  await page.getByRole('button', { name: 'bpa_final_1.act_ru_task' }).click();
  const review = page.locator(`#review-panel-${id}`);
  await expect(review.getByText('3 suggestions awaiting review')).toBeVisible();

  // Column: approve with an edit, and reject another.
  await review.locator(`#ai-col-${id}-id_`).fill('Unique id of the task.');
  await review.getByRole('button', { name: 'Approve description of id_' }).click();
  await expect.poll(() => reviews.length).toBe(1);
  expect(reviews[0]).toEqual({ status: null, columns: [{ name: 'id_', status: 'APPROVED', description: 'Unique id of the task.' }] });
  await review.getByRole('button', { name: 'Reject description of name_' }).click();
  await expect.poll(() => reviews.length).toBe(2);
  expect(reviews[1]).toEqual({ status: null, columns: [{ name: 'name_', status: 'REJECTED' }] });

  // Table: approve the suggestion as it is; the queue empties.
  await review.getByRole('button', { name: 'Approve', exact: true }).click();
  await expect.poll(() => reviews.length).toBe(3);
  expect(reviews[2]).toEqual({ status: 'APPROVED', columns: [] });
  await expect(page.getByText('Nothing to review')).toBeVisible();
});

test('AI is hidden when disabled (real backend)', async ({ page }) => {
  await signIn(page, ADMIN);
  const status = await page.request.get('/api/ai/status');
  if (status.ok()) expect(((await status.json()) as { enabled: boolean }).enabled).toBe(false);
  else expect([404, 503]).toContain(status.status());

  await expect(page.getByRole('navigation', { name: 'Main' })).toBeVisible();
  await expect(page.locator('[data-test="topbar-ask"]')).toHaveCount(0);
  await expect(page.locator('[data-test="home-ask"]')).toHaveCount(0);

  await page.goto(`/reports/new?datasetId=${setup.datasetId}`);
  await expect(page.locator('#report-name')).toBeVisible();
  await page.locator('[data-field="create_time"]').getByRole('button', { name: 'Add Create Time', exact: true }).click();
  await page.getByRole('button', { name: 'Add Row count' }).click();
  await expect(page.locator('[data-test="result-meta"]')).toContainText(/\d+ rows?/);
  await expect(page.locator('[data-test="ai-ask"]')).toHaveCount(0);
  await expect(page.locator('[data-test="ai-explain"]')).toHaveCount(0);

  if (created.reports.length) {
    await page.goto(`/reports/${created.reports[0]}`);
    await expect(page.getByRole('heading', { level: 1, name: names.report })).toBeVisible();
    await expect(page.locator('[data-test="ai-explain"]')).toHaveCount(0);
  }

  await page.goto('/ask');
  await expect(page).not.toHaveURL(/\/ask/);

  await page.goto('/admin/ai-descriptions');
  const hint = page.locator('[data-test="ai-off-hint"]');
  await expect(hint).toBeVisible();
  for (const v of ['EASYBI_AI_ENABLED', 'EASYBI_AI_PROVIDER', 'EASYBI_AI_MODEL', 'EASYBI_AI_API_KEY', 'EASYBI_AI_BASE_URL']) await expect(hint).toContainText(v);
  await expect(page.getByRole('button', { name: /Start job/ })).toBeDisabled();
});
