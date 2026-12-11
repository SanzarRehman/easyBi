import { expect, test } from '@playwright/test';
import { ANALYST, PASSWORD, SSO_BUTTON, signIn, signOut, skipWhatsNew } from './support';

test.describe('sign-in', () => {
  test('signed-out users are sent to the login page, which offers single sign-on', async ({ page }) => {
    await page.goto('/catalog');
    await expect(page).toHaveURL(/\/login\?returnUrl=%2Fcatalog/);
    await expect(page.getByRole('heading', { name: 'Welcome to EasyBI' })).toBeVisible();
    await expect(page.getByRole('button', { name: SSO_BUTTON })).toBeVisible();
  });

  test('an error sent back by the server is shown on the login page', async ({ page }) => {
    await page.goto('/login?error=' + encodeURIComponent('Your account is disabled'));
    await expect(page.getByRole('alert')).toContainText('Your account is disabled');
  });

  test('Keycloak sign-in returns to the page that was asked for, and sign-out ends the session', async ({ page }) => {
    await skipWhatsNew(page);
    await page.goto('/catalog/search?q=calendar');
    await expect(page).toHaveURL(/\/login/);
    await page.getByRole('button', { name: SSO_BUTTON }).click();
    await page.locator('#username').fill(ANALYST);
    await page.locator('#password').fill(PASSWORD);
    await page.locator('#kc-login').click();
    await expect(page).toHaveURL(/\/catalog\/search\?q=calendar/);
    await expect(page.getByRole('heading', { name: 'Search the catalog' })).toBeVisible();

    await signOut(page);
    await page.goto('/');
    await expect(page).toHaveURL(/\/login/);
  });

  test('an analyst does not see or reach administration', async ({ page }) => {
    await signIn(page, ANALYST);
    const nav = page.getByRole('navigation', { name: 'Main' });
    await expect(nav.getByRole('link', { name: 'Data', exact: true })).toBeVisible();
    await expect(nav.getByRole('link', { name: 'Admin', exact: true })).toHaveCount(0);
    await nav.getByRole('link', { name: 'Data', exact: true }).click();
    const panel = page.getByRole('navigation', { name: 'Data' });
    await expect(panel.getByRole('link', { name: 'Data catalog' })).toBeVisible();
    await expect(panel.getByRole('link', { name: 'Metadata scans' })).toHaveCount(0);

    for (const path of ['/admin/access', '/admin/users', '/scans']) {
      await page.goto(path);
      await expect(page.getByText("You don't have access to this page")).toBeVisible();
    }
    // The backend refuses too, whatever the UI does.
    const response = await page.request.get('/api/access/attributes');
    expect(response.status()).toBe(403);
  });
});
