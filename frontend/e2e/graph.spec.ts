import { Page, expect, test } from '@playwright/test';
import { ADMIN, ANALYST, pickTable, signIn } from './support';

/** bpa_final_1 tables used by the suite (Keycloak dev realm + bpa-smoke source, graph scope bpa_final_1). */
const CALENDAR = { id: 21, schema: 'bpa_final_1', name: 'act_business_calendar' };
const TASK = { id: 94, schema: 'bpa_final_1', name: 'act_ru_task' };
const APPDEF = { schema: 'bpa_final_1', name: 'act_app_appdef' };
const RESOURCE = { schema: 'bpa_final_1', name: 'act_app_deployment_resource' };

/** The hand-made self-join the suite creates and deletes again. */
const MANUAL = `${CALENDAR.name}(key) → ${CALENDAR.name}(name)`;

interface Relationship {
  id: number;
  method: string;
  source: { tableId: number; columns: string[] };
  target: { tableId: number; columns: string[] };
}

async function xsrf(page: Page): Promise<Record<string, string>> {
  const cookies = await page.context().cookies();
  return { 'X-XSRF-TOKEN': cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '' };
}

/** Deletes the suite's manual self-join on the calendar table, left over from an interrupted run. */
async function deleteSuiteRelationship(page: Page): Promise<void> {
  const headers = await xsrf(page);
  const response = await page.request.get(`/api/relationships?tableId=${CALENDAR.id}&method=HUMAN_DEFINED&size=100`);
  expect(response.ok()).toBeTruthy();
  const { items } = (await response.json()) as { items: Relationship[] };
  for (const r of items) {
    const ours =
      r.source.tableId === CALENDAR.id && r.target.tableId === CALENDAR.id && r.source.columns.join() === 'key' && r.target.columns.join() === 'name';
    if (ours) expect((await page.request.delete(`/api/relationships/${r.id}`, { headers })).status()).toBe(204);
  }
}

test.describe('relationships, join paths, lineage and profiling (steward)', () => {
  test.beforeEach(async ({ page }) => {
    await signIn(page, ADMIN);
  });

  test('a steward defines a relationship by hand and deletes it again', async ({ page }) => {
    await deleteSuiteRelationship(page);
    await page.goto(`/catalog/relationships?state=ALL&tableId=${CALENDAR.id}`);
    await expect(page.getByRole('heading', { name: 'Relationships', exact: true })).toBeVisible();

    await page.locator('[data-test="rel-create"]').click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByRole('heading', { name: 'New relationship' })).toBeVisible();
    // The page's table filter pre-fills the source table; pick it only when the dialog asks for it.
    if (await dialog.locator('input#rel-source').count()) await pickTable(page, '#rel-source', CALENDAR.schema, CALENDAR.name);
    await expect(dialog).toContainText(`${CALENDAR.schema}.${CALENDAR.name}`);
    await pickTable(page, '#rel-target', CALENDAR.schema, CALENDAR.name);
    await dialog.locator('#rel-s0').selectOption('key');
    await dialog.locator('#rel-t0').selectOption('name');
    await dialog.getByRole('button', { name: 'Create relationship', exact: true }).click();
    await expect(dialog).toBeHidden();
    await expect(page.getByText('Relationship created.')).toBeVisible();

    const remove = page.getByRole('button', { name: `Delete ${MANUAL}`, exact: true });
    await expect(remove).toBeVisible();
    await remove.click();
    await page.getByRole('alertdialog').getByRole('button', { name: 'Delete', exact: true }).click();
    await expect(page.getByText('Relationship deleted.')).toBeVisible();
    await expect(remove).toHaveCount(0);
  });

  test('finds the join path between two tables', async ({ page }) => {
    await page.goto('/catalog/graph?tab=join-path');
    await expect(page.locator('#jp-from')).toBeVisible();
    await pickTable(page, '#jp-from', APPDEF.schema, APPDEF.name);
    await pickTable(page, '#jp-to', RESOURCE.schema, RESOURCE.name);
    await page.locator('[data-test="jp-find"]').click();
    const result = page.locator('[data-test="jp-result"]');
    await expect(result).toBeVisible();
    await expect(result).toContainText('2 joins');
    await expect(result).toContainText(/bpa_final_1\.act_app_deployment(?!_)/);
    await expect(result.locator('[data-test="hop-0"]')).toContainText('deployment_id_ = id_');
    await expect(result.locator('[data-test="hop-1"]')).toContainText('id_ = deployment_id_');
  });

  test('shows lineage and impact on a table', async ({ page }) => {
    await page.goto(`/catalog/tables/${TASK.id}`);
    await page.getByRole('tab', { name: 'Lineage', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Lineage', exact: true })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Impact', exact: true })).toBeVisible();
    await expect(page.locator('[data-test="lineage-downstream"]').getByRole('link').first()).toBeVisible();
    await page.locator('[data-test="lineage-depth"]').selectOption('1');
    await expect(page.locator('[data-test="lineage-downstream"]')).toBeVisible();
  });

  test('runs a column profile', async ({ page }) => {
    await page.goto(`/catalog/tables/${CALENDAR.id}?tab=profile`);
    await expect(page.getByRole('heading', { name: 'Column profile' })).toBeVisible();
    const started = page.waitForResponse((r) => r.url().includes('/api/profiles') && r.request().method() === 'POST');
    await page.locator('[data-test="profile-run"]').click();
    expect((await started).ok()).toBeTruthy();
    await expect(page.locator('[data-test="profile-running"]')).toBeHidden({ timeout: 60_000 });
    await expect(page.locator('[data-test="profile-summary"]')).toBeVisible();
    await expect(page.locator('[data-profile-column="key"]')).toBeVisible();
  });
});

test.describe('profiling is for data stewards only (analyst)', () => {
  test('an analyst sees lineage but no Profile tab', async ({ page }) => {
    await signIn(page, ANALYST);
    await page.goto(`/catalog/tables/${CALENDAR.id}?tab=profile`);
    await expect(page.getByRole('tab', { name: /^Columns/ })).toHaveAttribute('aria-selected', 'true');
    await expect(page.getByRole('tab', { name: 'Lineage', exact: true })).toBeVisible();
    await expect(page.getByRole('tab', { name: 'Profile', exact: true })).toHaveCount(0);
    await expect(page.getByRole('heading', { name: 'Column profile' })).toHaveCount(0);
  });
});
