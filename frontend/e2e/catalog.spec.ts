import { expect, test } from '@playwright/test';
import { ADMIN, signIn } from './support';

test.describe('catalog and administration screens (admin)', () => {
  test.beforeEach(async ({ page }) => {
    await signIn(page, ADMIN);
  });

  test('home shows catalog numbers and the last scan', async ({ page }) => {
    await expect(page.getByRole('heading', { name: /Good (morning|afternoon|evening)/ })).toBeVisible();
    await expect(page.locator('eb-stat-tile[label="Tables"]')).toContainText(/\d/);
    await expect(page.getByText('Last metadata scan')).toBeVisible();
  });

  test('schema browser lists schemas and virtualised tables with a server-side filter', async ({ page }) => {
    await page.goto('/catalog');
    const schemas = page.getByRole('complementary', { name: 'Schemas' });
    await expect(schemas.getByRole('link')).toHaveCount(41);
    await schemas.getByRole('link', { name: /bpa_forms_it/ }).click();
    await expect(page.getByRole('status').filter({ hasText: 'Showing' })).toContainText('of 127');
    await page.getByLabel('Filter tables by name').fill('calendar');
    await expect(page.getByRole('status').filter({ hasText: 'Showing' })).toContainText(/Showing \d+ of \d+/);
    await expect(page.getByRole('row').filter({ hasText: 'act_business_calendar' })).toBeVisible();
  });

  test('table detail shows keys and relationships in both directions', async ({ page }) => {
    await page.goto('/catalog/tables/85');
    await page.getByRole('tab', { name: /Keys & indexes/ }).click();
    await expect(page.getByRole('heading', { name: 'Indexes' })).toBeVisible();
    await page.getByRole('tab', { name: /Relationships/ }).click();
    await expect(page.getByRole('heading', { name: /References/ })).toBeVisible();
    await expect(page.getByRole('heading', { name: /Referenced by/ })).toBeVisible();
  });

  test('scans page shows the source connection and history', async ({ page }) => {
    await page.goto('/scans');
    await expect(page.getByText('Connected')).toBeVisible();
    await expect(page.getByText('Read-only session')).toBeVisible();
    await expect(page.getByRole('table', { name: 'Recent metadata scans' }).getByRole('row')).not.toHaveCount(1);
  });

  test('users page explains that Keycloak manages accounts', async ({ page }) => {
    await page.goto('/admin/users');
    await expect(page.getByText('Accounts, passwords and roles are managed in Keycloak')).toBeVisible();
    await expect(page.getByRole('button', { name: 'New user' })).toBeDisabled();
  });
});
