import { Page, Request, expect, test } from '@playwright/test';
import { ADMIN, signIn } from './support';
import { Created, cleanUp } from './analytics-support';

/**
 * Wave 7 analytics against the live stack, as the admin:
 * a dataset over bpa_final_1.act_ru_task with a calculated field (first with a deliberate error, underlined, then fixed
 * with autocomplete) → a report using it with "Show value as" running total and percent of total → Top N with
 * "Others" → saved, reopened without losing anything → View SQL.
 * Everything is created as `e2e-…` in its own workspace and removed again in afterAll, also when a step fails.
 */
const stamp = Date.now();
const names = {
  workspace: `e2e-advanced-${stamp}`,
  dataset: `e2e-advanced-tasks-${stamp}`,
  report: `e2e-advanced-report-${stamp}`,
};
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

function idFrom(page: Page, pattern: RegExp): number {
  const match = page.url().match(pattern);
  expect(match, `id in ${page.url()}`).not.toBeNull();
  return Number(match![1]);
}

/** The next POST /api/query whose definition passes `match`. */
function queryRun(page: Page, match: (definition: Record<string, unknown>) => boolean): Promise<Request> {
  return page.waitForRequest((r) => r.method() === 'POST' && new URL(r.url()).pathname === '/api/query' && match(r.postDataJSON() as Record<string, unknown>));
}

test('admin: calculated field → show value as → top N with Others → view SQL', async ({ page }) => {
  await signIn(page, ADMIN);

  // A workspace of our own, so cleanup never touches anything else.
  await page.goto('/workspaces');
  await page.getByRole('button', { name: 'New workspace' }).first().click();
  await expect(page.locator('#ws-name')).toBeFocused();
  await page.locator('#ws-name').fill(names.workspace);
  await expect(page.locator('#ws-name')).toHaveValue(names.workspace);
  await page.getByRole('button', { name: 'Create workspace' }).click();
  await expect(page.getByRole('heading', { level: 1, name: names.workspace })).toBeVisible();
  created.workspaces.push(idFrom(page, /\/workspaces\/(\d+)/));

  // Dataset over act_ru_task (read-only source; only EasyBI metadata is written).
  await page.goto(`/datasets/new?workspaceId=${created.workspaces[0]}`);
  await expect(page.getByRole('heading', { level: 1, name: 'New dataset' })).toBeVisible();
  await page.locator('#ds-name').fill(names.dataset);
  await page.locator('#ds-base').fill('act_ru_task');
  await page.getByRole('option', { name: /^bpa_final_1\.act_ru_task\b/ }).click();
  await expect(page.locator('[data-alias="act_ru_task"]')).toBeVisible();
  await expect(page.locator('[data-test="validation-state"]')).toContainText('Valid');
  await page.getByRole('button', { name: /^\s*Create dataset\s*$/ }).click();
  await expect(page).toHaveURL(/\/datasets\/\d+$/);
  created.datasets.push(idFrom(page, /\/datasets\/(\d+)$/));

  // Calculated field: a misspelt field is underlined where it is, then fixed with autocomplete.
  const calcs = page.locator('[data-test="calculated-fields"]');
  await calcs.locator('[data-test="add-calculated-field"]').click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.locator('[data-test="formula-dialog"]')).toBeVisible();
  await dialog.getByLabel('Label', { exact: true }).fill('Double priority');
  await expect(dialog.getByLabel('Name', { exact: true })).toHaveValue('double_priority');
  const formula = dialog.locator('#formula-expression');
  await formula.fill('[priorty] * 2');
  await expect(dialog.locator('[data-test="formula-error-span"]')).toHaveText('[priorty]');
  await expect(dialog.locator('[data-test="formula-error"]').first()).toContainText(/priorty/);
  await expect(dialog.locator('[data-test="formula-save"]')).toBeDisabled();

  await formula.fill('');
  await formula.pressSequentially('[prio');
  const suggestions = dialog.locator('[data-test="formula-suggestions"]');
  await expect(suggestions.getByRole('option').first()).toContainText('Priority');
  await formula.press('Enter');
  await expect(formula).toHaveValue('[priority]');
  await formula.pressSequentially(' * 2');
  await expect(formula).toHaveValue('[priority] * 2');
  await expect(dialog.locator('[data-test="formula-error-span"]')).toHaveCount(0);
  await expect(dialog.locator('[data-test="formula-preview"]')).toContainText('Row formula');
  await expect(dialog.locator('[data-test="formula-save"]')).toBeEnabled();
  await dialog.locator('[data-test="formula-save"]').click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(calcs.locator('[data-calc="double_priority"]')).toBeVisible();
  await expect(calcs.locator('[data-test="calc-error"]')).toHaveCount(0);

  await page.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page.getByText('Dataset saved.')).toBeVisible();
  await expect(calcs.locator('[data-calc="double_priority"]')).toContainText('Row');
  await page.getByRole('button', { name: 'Publish', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Unpublish', exact: true })).toBeVisible();

  // Report: tasks per month of creation, with the formula and row count as values.
  await page.goto(`/reports/new?datasetId=${created.datasets[0]}`);
  await page.getByRole('radio', { name: 'Column', exact: true }).click();
  await page.locator('[data-field="create_time"]').getByRole('button', { name: 'Add Create Time', exact: true }).click();
  const formulaRow = page.locator('[data-test="formula-group"] [data-field="double_priority"]');
  await expect(formulaRow).toBeVisible();
  await formulaRow.getByRole('button', { name: 'Add Double priority', exact: true }).click();
  await page.getByRole('button', { name: 'Add Row count', exact: true }).click();
  const values = page.locator('#eb-well-values');
  await expect(values.locator('[data-chip="double_priority"]')).toBeVisible();
  await expect(values.locator('[data-chip="double_priority"] .fx')).toBeVisible();
  await expect(page.locator('[data-test="result-meta"]')).toContainText(/\d+ rows?/);

  // Show value as: running total of the formula, percent of total of the row count.
  const running = queryRun(page, (q) => JSON.stringify(q['measures']).includes('"RUNNING_TOTAL"'));
  await values.locator('[data-chip="double_priority"] [data-test="measure-options"]').click();
  await page.getByRole('menu').locator('[data-modifier="RUNNING_TOTAL"]').click();
  await running;
  await expect(values.locator('[data-chip="double_priority"] [data-test="modifier-badge"]')).toContainText('Running total');

  const percent = queryRun(page, (q) => JSON.stringify(q['measures']).includes('"PERCENT_OF_TOTAL"'));
  await values.locator('[data-chip="row_count"] [data-test="measure-options"]').click();
  await page.getByRole('menu').locator('[data-modifier="PERCENT_OF_TOTAL"]').click();
  await percent;
  await expect(values.locator('[data-chip="row_count"] [data-test="modifier-badge"]')).toContainText('% of total');
  await expect(page.locator('[data-test="query-errors"]')).toHaveCount(0);
  await expect(page.locator('eb-chart [role="img"]')).toBeVisible();

  // Top 3 months by row count, the rest folded into "Others".
  const topN = page.locator('[data-test="top-n"]');
  await topN.locator('[data-test="top-n-switch"]').check();
  await topN.locator('#topn-n').fill('3');
  await topN.locator('#topn-by').selectOption('__rows__');
  const others = topN.locator('[data-test="top-n-others"]');
  await expect(others).toBeEnabled();
  const folded = queryRun(page, (q) => {
    const t = q['topN'] as { n?: number; others?: boolean; field?: string | null } | undefined;
    return !!t && t.n === 3 && t.others === true && t.field === null;
  });
  await others.check();
  await folded;
  await expect(page.locator('[data-test="query-errors"]')).toHaveCount(0);
  await expect(topN.locator('[data-test="top-n-error"]')).toHaveCount(0);
  await expect(page.locator('[data-test="result-meta"]')).toContainText(/\d+ rows?/);

  // Save, then reopen: formula, modifiers and top N come back.
  await page.getByRole('button', { name: 'Save', exact: true }).click();
  const save = page.getByRole('dialog');
  await save.locator('#save-name').fill(names.report);
  await save.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page).toHaveURL(/\/reports\/\d+\/edit$/);
  created.reports.push(idFrom(page, /\/reports\/(\d+)\/edit$/));
  await page.reload();
  await expect(page.locator('#report-name')).toHaveValue(names.report);
  await expect(values.locator('[data-chip="double_priority"] [data-test="modifier-badge"]')).toContainText('Running total');
  await expect(values.locator('[data-chip="row_count"] [data-test="modifier-badge"]')).toContainText('% of total');
  await expect(topN.locator('#topn-n')).toHaveValue('3');
  await expect(others).toBeChecked();

  // View SQL (admins and BI developers): the compiled statement and its parameters, read-only.
  await page.locator('[data-test="view-sql"]').click();
  const sql = page.getByRole('dialog');
  await expect(sql.locator('[data-test="explain-sql"]')).toContainText(/select/i);
  await expect(sql.locator('[data-test="sql-dialect"]')).toBeVisible();
  await expect(sql.locator('[data-test="explain-params"]')).toBeVisible();
  await sql.getByRole('button', { name: 'Close', exact: true }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
});
