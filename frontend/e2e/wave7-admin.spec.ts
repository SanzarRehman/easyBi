import { Page, expect, test } from '@playwright/test';
import { apiGet, apiPost } from './ai-support';
import { ADMIN, signIn } from './support';

/**
 * Wave 7 administration against the real backend (dev stack: AI off, the bpa-smoke source as connection "primary"):
 * custom SQL tables (write, check, fix, save, find in the catalog, delete; read-only for BI developers), Search &
 * embeddings (keyword-only while AI is off) and Accuracy (gold sets listed; starting a run explains that AI must be
 * configured). No copies of bpa tables are made. Everything created is named e2e_… / e2e-… and deleted again.
 */

const VT_NAME = 'e2e_open_tasks';
const GOOD_SQL = 'select id_, name_ from bpa_final_1.act_ru_task';
const BAD_SQL = 'select id_, name_ from bpa_final_1.act_ru_task where';

interface VirtualRow {
  id: number;
  name: string;
}

async function xsrf(page: Page): Promise<Record<string, string>> {
  const cookies = await page.context().cookies();
  return { 'X-XSRF-TOKEN': cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '' };
}

/** The id of the server-defined source connection (key "primary"). */
async function primaryConnectionId(page: Page): Promise<number> {
  const list = await apiGet<{ id: number; key: string }[]>(page, '/api/connections');
  const primary = list.find((c) => c.key === 'primary');
  expect(primary, 'the primary connection').toBeTruthy();
  return primary!.id;
}

/** Deletes the custom SQL tables this suite creates (names starting with e2e_), with force. */
async function deleteE2eVirtualTables(page: Page): Promise<void> {
  const response = await page.request.get('/api/virtual-tables');
  if (!response.ok()) return;
  for (const t of ((await response.json()) as VirtualRow[]).filter((x) => x.name.startsWith('e2e_'))) {
    const deleted = await page.request.delete(`/api/virtual-tables/${t.id}?force=true`, { headers: await xsrf(page) });
    expect([204, 404]).toContain(deleted.status());
  }
}

test.describe('wave 7 administration', () => {
  test.afterEach(async ({ page }) => {
    await deleteE2eVirtualTables(page);
  });

  test('admin writes a custom SQL table: an error first, then columns, catalog, delete', async ({ page }) => {
    await signIn(page, ADMIN, '/');
    await deleteE2eVirtualTables(page);
    const connectionId = await primaryConnectionId(page);

    await page.goto(`/data/connections/${connectionId}?tab=sql`);
    await expect(page.getByRole('tab', { name: /^Custom SQL tables/ })).toHaveAttribute('aria-selected', 'true');
    await page.locator('[data-test="vt-new"]').click();
    await expect(page).toHaveURL(new RegExp(`/catalog/custom-sql/new\\?connectionId=${connectionId}$`));

    await page.getByLabel('Name', { exact: true }).fill(VT_NAME);
    const sql = page.locator('[data-test="sql-input"]');
    await sql.fill(BAD_SQL);
    await page.locator('[data-test="vt-check"]').click();
    await expect(page.locator('[data-test="sql-errors"]')).toBeVisible();
    await expect(page.locator('[data-test="sql-error"]').first()).not.toBeEmpty();
    await expect(page.locator('[data-test="vt-check-result"]')).toHaveCount(0);

    await sql.fill(GOOD_SQL);
    await expect(page.locator('[data-test="sql-errors"]')).toHaveCount(0);
    await page.locator('[data-test="vt-check"]').click();
    const result = page.locator('[data-test="vt-check-result"]');
    await expect(result).toContainText('Check passed');
    await expect(result).toContainText('bpa_final_1.act_ru_task');
    await expect(result.locator('[data-test="vt-column"]')).toHaveCount(2);
    await expect(result.locator('[data-test="vt-column"]').first()).toContainText('id_');

    await page.locator('[data-test="vt-save"]').click();
    await expect(page).toHaveURL(/\/catalog\/custom-sql\/\d+$/);
    await expect(page.locator('[data-test="vt-title"]')).toHaveText(VT_NAME);
    const detailUrl = page.url();

    // It is in the catalog, under easybi_virtual, as Custom SQL and without a Profile tab.
    await page.locator('[data-test="vt-catalog"]').click();
    await expect(page).toHaveURL(/\/catalog\/tables\/\d+/);
    await expect(page.getByRole('heading', { level: 1, name: VT_NAME, exact: true })).toBeVisible();
    await expect(page.locator('[data-test="custom-sql-badge"]')).toBeVisible();
    await expect(page.getByRole('tab', { name: /^Profile/ })).toHaveCount(0);
    await expect(page.locator('[data-test="custom-sql-link"]')).toBeVisible();

    // Delete, from the editor; it goes back to the connection's Custom SQL tab.
    await page.goto(detailUrl);
    await page.locator('[data-test="vt-delete"]').click();
    const confirm = page.getByRole('alertdialog');
    await expect(confirm).toContainText(VT_NAME);
    await confirm.getByRole('button', { name: 'Delete', exact: true }).click();
    await expect(page).toHaveURL(new RegExp(`/data/connections/${connectionId}\\?tab=sql$`));
    await expect(page.locator(`[data-test="vt-row"][data-name="${VT_NAME}"]`)).toHaveCount(0);
  });

  test('a BI developer sees custom SQL tables read-only', async ({ page }) => {
    // The dev realm has no BI developer: the admin signs in and the UI is told the user is a BI developer only.
    // The backend still answers as the admin; what is checked here is what the UI offers.
    await page.route('**/api/auth/me', async (route) => {
      const response = await route.fetch();
      if (response.status() !== 200) return route.fulfill({ response });
      const me = await response.json();
      return route.fulfill({ response, json: { ...me, roles: ['BI_DEVELOPER'] } });
    });
    await signIn(page, ADMIN, '/');
    await deleteE2eVirtualTables(page);
    const connectionId = await primaryConnectionId(page);
    const created = await apiPost<VirtualRow>(page, '/api/virtual-tables', { connectionId, name: VT_NAME, description: 'e2e', sql: GOOD_SQL });

    await page.goto('/catalog/custom-sql');
    await expect(page.getByRole('heading', { level: 1, name: 'Custom SQL tables', exact: true })).toBeVisible();
    await expect(page.locator('[data-test="vt-new-page"]')).toHaveCount(0);
    const row = page.locator(`[data-test="vt-row"][data-name="${VT_NAME}"]`);
    await expect(row).toBeVisible();
    await row.getByRole('link', { name: VT_NAME, exact: true }).click();

    await expect(page).toHaveURL(new RegExp(`/catalog/custom-sql/${created.id}$`));
    await expect(page.locator('[data-test="vt-readonly"]')).toBeVisible();
    await expect(page.locator('[data-test="sql-input"]')).toHaveAttribute('readonly', '');
    await expect(page.locator('[data-test="sql-input"]')).toHaveValue(GOOD_SQL);
    for (const action of ['vt-check', 'vt-save', 'vt-refresh', 'vt-delete']) {
      await expect(page.locator(`[data-test="${action}"]`)).toHaveCount(0);
    }
    await expect(page.locator('[data-test="vt-columns"] [data-test="vt-column"]')).toHaveCount(2);
  });

  test('Search & embeddings: keyword-only while AI is off', async ({ page }) => {
    await signIn(page, ADMIN, '/admin/ai-search');
    await expect(page.getByRole('heading', { level: 1, name: 'Search & embeddings', exact: true })).toBeVisible();
    await expect(page.locator('[data-test="emb-mode"]')).toHaveText(/Keywords only/);
    await expect(page.locator('[data-test="emb-reason"]')).toBeVisible();
    await expect(page.locator('[data-test="emb-objects"]')).toBeVisible();
  });

  test('Accuracy: gold sets are listed; starting a run explains that AI must be configured', async ({ page }) => {
    await signIn(page, ADMIN, '/');
    const space = await apiPost<{ id: number }>(page, '/api/workspaces', { name: `e2e-accuracy-${Date.now()}`, description: null });
    try {
      await page.goto('/admin/ai-accuracy');
      await expect(page.getByRole('heading', { level: 1, name: 'Accuracy', exact: true })).toBeVisible();
      await expect(page.locator('[data-test="gold-set"]').first()).toBeVisible();

      await page.locator('[data-test="run-workspace"]').selectOption(String(space.id));
      await page.locator('[data-test="run-limit"]').fill('1');
      await page.locator('[data-test="run-start"]').click();
      const off = page.locator('[data-test="eval-ai-off"]');
      await expect(off).toBeVisible();
      await expect(off).toContainText('Configure an AI provider first');
      await expect(page).toHaveURL(/\/admin\/ai-accuracy$/);
    } finally {
      const deleted = await page.request.delete(`/api/workspaces/${space.id}`, { headers: await xsrf(page) });
      expect([204, 404]).toContain(deleted.status());
    }
  });
});
