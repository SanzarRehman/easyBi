import { Page, expect, test } from '@playwright/test';
import { ADMIN, ANALYST, signIn } from './support';
import { Created, cleanUp, dragBy, workspaceMember } from './analytics-support';

/**
 * Analytics flows against the live stack: dataset with a join → report → publish; dashboard with two report tiles and
 * a text tile → drag/resize → filter → view; workspace members viewing the published dashboard.
 * Everything is created as `e2e-…` and removed again in afterAll, also when a step fails.
 */
const VIEWER = process.env['E2E_VIEWER'] ?? 'south.viewer';
const stamp = Date.now();
const names = {
  workspace: `e2e-analytics-${stamp}`,
  dataset: `e2e-tasks-${stamp}`,
  report: `e2e-tasks-by-month-${stamp}`,
  report2: `e2e-tasks-by-process-${stamp}`,
  dashboard: `e2e-dashboard-${stamp}`,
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

test('admin: workspace → dataset with a join → report → publish', async ({ page, browser }) => {
  // People appear in the user directory after their first sign-in: make sure the analyst and viewer have signed in once.
  for (const user of [ANALYST, VIEWER]) {
    const first = await browser.newPage();
    await signIn(first, user);
    await first.close();
  }
  await signIn(page, ADMIN);

  // Workspace with the analyst as contributor and the viewer as viewer.
  await page.goto('/workspaces');
  await page.getByRole('button', { name: 'New workspace' }).first().click();
  await expect(page.locator('#ws-name')).toBeFocused(); // dialog rendered and bound
  await page.locator('#ws-name').fill(names.workspace);
  await expect(page.locator('#ws-name')).toHaveValue(names.workspace);
  await page.getByRole('button', { name: 'Create workspace' }).click();
  await expect(page.getByRole('heading', { level: 1, name: names.workspace })).toBeVisible();
  created.workspaces.push(idFrom(page, /\/workspaces\/(\d+)/));
  await page.getByRole('tab', { name: /Members/ }).click(); // the space page opens on Overview
  await workspaceMember(page, ANALYST, 'CONTRIBUTOR');
  await workspaceMember(page, VIEWER, 'VIEWER');

  // Dataset: act_ru_task joined to its process definition (suggested many-to-one join).
  await page.goto(`/datasets/new?workspaceId=${created.workspaces[0]}`);
  await expect(page.getByRole('heading', { level: 1, name: 'New dataset' })).toBeVisible();
  await page.locator('#ds-name').fill(names.dataset);
  await page.locator('#ds-base').fill('act_ru_task');
  await page.getByRole('option', { name: /^bpa_final_1\.act_ru_task\b/ }).click();
  await expect(page.locator('[data-alias="act_ru_task"]')).toBeVisible();
  await page.getByRole('button', { name: /Add join to act_re_procdef/ }).click();
  await expect(page.locator('[data-alias="act_re_procdef"]')).toBeVisible();
  await expect(page.locator('[data-test="validation-state"]')).toContainText('Valid');
  await page.getByRole('button', { name: /Create dataset/ }).click();
  await expect(page).toHaveURL(/\/datasets\/\d+$/);
  created.datasets.push(idFrom(page, /\/datasets\/(\d+)$/));
  await page.getByRole('button', { name: 'Publish' }).click();
  await expect(page.getByRole('button', { name: 'Unpublish' })).toBeVisible();

  // Report: column chart of tasks per month of creation.
  await page.goto(`/reports/new?datasetId=${created.datasets[0]}`);
  await page.getByRole('radio', { name: 'Column', exact: true }).click();
  await page.locator('[data-field="create_time"]').getByRole('button', { name: 'Add Create Time', exact: true }).click();
  await page.getByRole('button', { name: 'Add Row count' }).click();
  const category = page.locator('#eb-well-category');
  await expect(category).toContainText('Create Time');
  await expect(category.getByRole('combobox')).toHaveValue('MONTH');
  await expect(page.locator('[data-test="result-meta"]')).toContainText(/\d+ rows?/);
  await expect(page.locator('eb-chart [role="img"]')).toBeVisible();
  await page.getByRole('button', { name: /Show SQL/ }).click();
  await expect(page.locator('#eb-result-sql')).toContainText(/select/i);

  await page.getByRole('button', { name: 'Save and publish' }).click();
  const save = page.getByRole('dialog');
  await save.locator('#save-name').fill(names.report);
  await save.getByRole('button', { name: 'Save and publish' }).click();
  await expect(page).toHaveURL(/\/reports\/\d+\/edit$/);
  created.reports.push(idFrom(page, /\/reports\/(\d+)\/edit$/));
  await expect(page.locator('#report-name')).toHaveValue(names.report);

  // Viewer page shows it published, with a CSV export.
  await page.goto(`/reports/${created.reports[0]}`);
  await expect(page.getByText(/Published v1/)).toBeVisible();
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Export CSV' }).click();
  expect((await download).suggestedFilename()).toMatch(/\.csv$/);

  // Second report: duplicate, switch to a bar chart by process name, publish.
  await page.getByRole('button', { name: 'Duplicate' }).click();
  await expect(page).toHaveURL(/\/reports\/\d+\/edit$/);
  created.reports.push(idFrom(page, /\/reports\/(\d+)\/edit$/));
  await page.locator('#report-name').fill(names.report2);
  await page.getByRole('radio', { name: 'Bar', exact: true }).click();
  await category.getByRole('button', { name: /^Remove/ }).first().click();
  await page.locator('[data-field="act_re_procdef_name"]').getByRole('button', { name: 'Add Act Re Procdef Name', exact: true }).click();
  await expect(category).toContainText('Act Re Procdef Name');
  await page.getByRole('button', { name: 'Save and publish' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Save and publish' }).click();
  await expect(page.getByText(/published/i).first()).toBeVisible();
});

test('admin: dashboard with two reports and a text tile, drag, resize, filter, view', async ({ page }) => {
  test.skip(created.reports.length < 2, 'needs the reports of the first test');
  await signIn(page, ADMIN);
  await page.goto('/dashboards');
  await page.getByRole('button', { name: 'New dashboard' }).first().click();
  await expect(page.locator('#dash-name')).toBeFocused(); // dialog rendered and bound
  await page.locator('#dash-ws').selectOption({ label: names.workspace });
  await page.locator('#dash-name').fill(names.dashboard);
  await expect(page.locator('#dash-name')).toHaveValue(names.dashboard);
  await page.getByRole('button', { name: 'Create and edit' }).click();
  await expect(page).toHaveURL(/\/dashboards\/\d+\/edit$/);
  created.dashboards.push(idFrom(page, /\/dashboards\/(\d+)\/edit$/));

  for (const report of [names.report, names.report2]) {
    await page.getByRole('button', { name: 'Add report' }).first().click();
    await page.getByRole('dialog').getByRole('button', { name: new RegExp(report) }).click();
  }
  await page.getByRole('button', { name: 'Add text' }).first().click();
  await page.locator('#tile-markdown').fill('## Notes\n- **Tasks** created per month');
  await page.getByRole('dialog').getByRole('button', { name: 'Done' }).click();

  const grid = page.getByRole('application', { name: 'Dashboard layout, 12 columns' });
  const tiles = grid.locator('.cell');
  await expect(tiles).toHaveCount(3);
  const text = tiles.nth(2);
  const before = await text.getAttribute('aria-label');

  // Drag the text tile by its grip, then resize the first tile from its corner.
  await dragBy(page, text.locator('.grip'), 700, 0);
  await expect(text).not.toHaveAttribute('aria-label', before!);
  const first = tiles.nth(0);
  const sizeBefore = (await first.getAttribute('aria-label'))!.match(/(\d+) columns wide/)![1];
  await dragBy(page, first.locator('.resize'), -150, 80);
  await expect(first).not.toHaveAttribute('aria-label', new RegExp(`${sizeBefore} columns wide`));

  // Keyboard: arrows move, Shift + arrows resize; the change is announced.
  await first.focus();
  await page.keyboard.press('Shift+ArrowRight');
  await expect(page.locator('[data-test="announcer"]')).not.toBeEmpty();

  // A dashboard filter on the process name.
  await page.getByRole('button', { name: /^Filters/ }).click();
  await page.getByRole('button', { name: 'Add filter' }).click();
  const panel = page.locator('#dash-filter-panel');
  await panel.locator('select').first().selectOption({ label: 'Act Re Procdef Name' });
  await expect(panel).toContainText('All values');

  await page.getByRole('button', { name: 'Save' }).click();
  await page.locator('#version-note').fill('e2e layout');
  await page.getByRole('dialog').getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText(/Saved as version/)).toBeVisible();
  await page.getByRole('button', { name: 'Publish' }).click();
  await expect(page.getByText('Dashboard published.')).toBeVisible();
  await page.getByRole('button', { name: 'Done' }).click();

  await expect(page).toHaveURL(new RegExp(`/dashboards/${created.dashboards[0]}$`));
  const view = page.getByRole('list', { name: 'Dashboard tiles' });
  await expect(view.locator('eb-dashboard-tile')).toHaveCount(3);
  await expect(view.getByRole('heading', { name: 'Notes' })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Dashboard filters' })).toBeVisible();
  await expect(view.locator('eb-chart [role="img"]').first()).toBeVisible();
});

test('members: analyst and viewer open the published dashboard; only the contributor may edit', async ({ browser }) => {
  test.skip(!created.dashboards.length, 'needs the dashboard of the previous test');
  const id = created.dashboards[0];
  for (const [user, canEdit] of [
    [ANALYST, true],
    [VIEWER, false],
  ] as const) {
    const page = await browser.newPage();
    try {
      await signIn(page, user);
      await page.goto('/dashboards');
      // The section panel's recent items may list it too: look in the page itself.
      await expect(page.locator('#eb-main').getByRole('link', { name: names.dashboard })).toBeVisible();
      await page.goto(`/dashboards/${id}`);
      await expect(page.getByRole('heading', { level: 1, name: names.dashboard })).toBeVisible();
      const view = page.getByRole('list', { name: 'Dashboard tiles' });
      await expect(view.locator('eb-dashboard-tile')).toHaveCount(3);
      await expect(view.locator('eb-chart [role="img"]').first()).toBeVisible();
      await expect(page.getByRole('link', { name: 'Edit' })).toHaveCount(canEdit ? 1 : 0);
      await page.goto(`/reports/${created.reports[0]}`);
      await expect(page.getByRole('heading', { level: 1 })).toContainText(names.report);
      await expect(page.getByRole('button', { name: 'Export CSV' })).toBeVisible();
      await expect(page.getByRole('link', { name: 'Edit' })).toHaveCount(canEdit ? 1 : 0);
    } finally {
      await page.close();
    }
  }
});
