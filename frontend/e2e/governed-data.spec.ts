import { expect, test } from '@playwright/test';
import { ADMIN, ANALYST, COLUMN_TABLE, ROW_TABLE, deleteSuitePolicies, pickTable, signIn, signOut } from './support';

// One story, in order: an admin sets up policies, checks them, the analyst sees them applied, the admin cleans up.
test.describe.configure({ mode: 'serial' });

test.describe('governed data access', () => {
  test('admin: data access screens and policy setup', async ({ page }) => {
    await signIn(page, ADMIN);
    await deleteSuitePolicies(page);

    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Admin', exact: true }).click();
    await page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Data access' }).click();
    await expect(page).toHaveURL(/\/admin\/access\/attributes/);
    await expect(page.getByRole('cell', { name: 'region', exact: true })).toBeVisible();
    await expect(page.getByRole('cell', { name: 'branch', exact: true })).toBeVisible();

    // Resolved claim values of the analyst.
    await page.getByRole('link', { name: 'User values' }).click();
    await page.locator('#uv-user').selectOption({ label: 'Nora North (north.analyst)' });
    await expect(page.getByRole('list', { name: 'region values' })).toContainText('NORTH');
    await expect(page.getByRole('list', { name: 'branch values' })).toContainText('B001');

    // Row policy: branch column limited to the user's branch values.
    await page.getByRole('link', { name: 'Row policies' }).click();
    await page.getByRole('button', { name: /new row policy/i }).click();
    await pickTable(page, '#policy-table', ROW_TABLE.schema, ROW_TABLE.name);
    await page.locator('#policy-column').selectOption(ROW_TABLE.column);
    const attributeValue = await page.locator('#policy-attribute option', { hasText: /^branch/ }).getAttribute('value');
    await page.locator('#policy-attribute').selectOption(attributeValue!);
    await page.getByRole('button', { name: 'Create policy' }).click();
    await expect(page.getByText('Policy created.')).toBeVisible();
    await expect(page.getByRole('row', { name: new RegExp(`${ROW_TABLE.name}.*${ROW_TABLE.column}`) })).toBeVisible();

    // Column policies on a second table: one masked, one hidden.
    await page.getByRole('link', { name: 'Column policies' }).click();
    for (const [column, action] of [
      [COLUMN_TABLE.masked, 'MASK_LAST4'],
      [COLUMN_TABLE.hidden, 'HIDE'],
    ] as const) {
      await page.getByRole('button', { name: /new column policy/i }).click();
      await pickTable(page, '#policy-table', COLUMN_TABLE.schema, ROW_TABLE.name);
      await page.locator('#policy-column').selectOption(column);
      await page.locator('#policy-action').selectOption(action);
      await page.getByRole('button', { name: 'Create policy' }).click();
      await expect(page.getByText('Policy created.').first()).toBeVisible();
    }
    await expect(page.locator('tbody tr')).toHaveCount(2);

    // Effective access of the analyst on the row-policy table.
    await page.getByRole('link', { name: 'Effective access' }).click();
    await page.locator('#eff-user').selectOption({ label: 'Nora North (north.analyst)' });
    await pickTable(page, '#eff-table', ROW_TABLE.schema, ROW_TABLE.name);
    const result = page.locator('section.result');
    await expect(result).toContainText('Row filters');
    await expect(result).toContainText('B001');
    await expect(result).toContainText('B002');

    await signOut(page);
  });

  test('analyst: search, table detail and governed preview', async ({ page }) => {
    await signIn(page, ANALYST);

    // Global search in the top bar, then the full results page.
    const search = page.getByRole('combobox', { name: 'Search the data catalog' });
    await search.fill('business calendar');
    await search.press('Enter');
    await expect(page).toHaveURL(/\/catalog\/search\?q=business%20calendar/);
    await page.getByRole('link', { name: new RegExp(`${ROW_TABLE.schema}\\.${ROW_TABLE.name}`) }).first().click();

    // Table detail.
    await expect(page.getByRole('heading', { level: 1, name: ROW_TABLE.name })).toBeVisible();
    await expect(page.getByRole('tab', { name: /Columns/ })).toHaveAttribute('aria-selected', 'true');
    await expect(page.locator('tr[data-column="branch"]')).toBeVisible();

    // Preview with a row filter.
    await page.getByRole('tab', { name: 'Data preview' }).click();
    const rowBanner = page.locator('[data-test="row-filter-banner"]');
    await expect(rowBanner).toBeVisible();
    await expect(rowBanner).toContainText('branch');
    await expect(rowBanner).toContainText('2 allowed values');

    // Preview with masked and hidden columns.
    await page.goto('/catalog/search?q=act_business_calendar');
    await page.getByRole('link', { name: new RegExp(`${COLUMN_TABLE.schema}\\.${ROW_TABLE.name}`) }).first().click();
    await page.getByRole('tab', { name: 'Data preview' }).click();
    const columnBanner = page.locator('[data-test="column-policy-banner"]');
    await expect(columnBanner).toContainText('1 masked column');
    await expect(columnBanner).toContainText('1 hidden column');
    await expect(columnBanner).toContainText(COLUMN_TABLE.hidden);
    await expect(page.locator('th.masked')).toContainText(COLUMN_TABLE.masked);
    await expect(page.locator('thead')).not.toContainText(COLUMN_TABLE.hidden);
  });

  test('admin: clean up', async ({ page }) => {
    await signIn(page, ADMIN);
    await deleteSuitePolicies(page);
    await page.goto('/admin/access/row-policies');
    await expect(page.getByText('No row policies yet')).toBeVisible();
  });
});
