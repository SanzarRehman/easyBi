import { expect, test } from '@playwright/test';
import { ADMIN, ANALYST, SSO_BUTTON, signIn } from './support';

// The wave-4 shell: sign-in page, rail + section panel, mobile tab bar, theme and the one-time "What's new".

test('the sign-in page shows the welcome, single sign-on first, and the product preview', async ({ page }) => {
  await page.goto('/login');
  await expect(page.getByRole('heading', { level: 1, name: 'Welcome to EasyBI' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'From question to dashboard.' })).toBeVisible();
  const sso = page.getByRole('button', { name: SSO_BUTTON });
  await expect(sso).toBeVisible();
  // The floating cards are decoration: hidden from assistive technology.
  await expect(page.locator('.stage')).toHaveAttribute('aria-hidden', 'true');
});

test('the rail moves between sections, with the section panel', async ({ page }) => {
  await signIn(page, ADMIN);
  const rail = page.getByRole('navigation', { name: 'Main' });
  // Feed's name ends with ", N unread" when there are unread items.
  const railLink = (label: string) => rail.getByRole('link', { name: new RegExp(`^${label}\\s*(,\\s*\\d+ unread)?$`) });
  const go = async (label: string, url: RegExp) => {
    await railLink(label).click();
    await expect(page).toHaveURL(url);
    await expect(railLink(label)).toHaveAttribute('aria-current', 'page');
  };

  await go('Library', /\/library/);
  const panel = page.getByRole('navigation', { name: 'Library' });
  await expect(panel.getByRole('link', { name: 'Dashboards' })).toBeVisible();
  await panel.getByRole('link', { name: 'Dashboards' }).click();
  await expect(page).toHaveURL(/\/dashboards$/);
  await expect(railLink('Library')).toHaveAttribute('aria-current', 'page');

  await go('Spaces', /\/workspaces$/);
  await expect(page.getByRole('navigation', { name: 'Spaces' }).getByRole('link', { name: 'All spaces' })).toBeVisible();
  await go('Feed', /\/feed$/);
  await go('Routines', /\/routines$/);
  await go('Data', /\/catalog/);
  await go('Home', /\/$/);

  // The panel can be hidden and shown again; the choice is kept.
  await go('Library', /\/library/);
  await page.getByRole('button', { name: 'Hide the Library panel' }).click();
  await expect(page.locator('[data-test="section-panel"]')).toHaveCount(0);
  await page.locator('[data-test="show-section-panel"]').click();
  await expect(page.locator('[data-test="section-panel"]')).toBeVisible();
});

test('on a phone the tab bar replaces the rail, and More holds the rest', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await signIn(page, ANALYST);
  const tabs = page.getByRole('navigation', { name: 'Main' });
  await expect(tabs.locator('[data-tab]').first()).toBeVisible();
  await expect(page.locator('[data-rail="home"]')).toBeHidden();

  await tabs.locator('[data-tab="library"]').click();
  await expect(page).toHaveURL(/\/library/);
  await expect(tabs.locator('[data-tab="library"]')).toHaveAttribute('aria-current', 'page');

  await tabs.locator('[data-tab="more"]').click();
  const sheet = page.getByRole('dialog', { name: 'More' });
  await expect(sheet).toBeVisible();
  await sheet.getByRole('link', { name: /Data catalog/ }).click();
  await expect(sheet).toHaveCount(0);
  await expect(page).toHaveURL(/\/catalog/);
  await expect(tabs.locator('[data-tab="more"]')).toHaveClass(/is-active/);
});

test('the theme toggle switches light and dark and is remembered', async ({ page }) => {
  await signIn(page, ANALYST);
  const html = page.locator('html');
  const before = (await html.getAttribute('data-theme')) ?? 'light';
  const after = before === 'light' ? 'dark' : 'light';
  await page.getByRole('button', { name: /account menu/i }).first().click();
  await page.locator('[data-test="theme-toggle"]').click();
  await expect(html).toHaveAttribute('data-theme', after);
  await page.reload();
  await expect(html).toHaveAttribute('data-theme', after);
});

test("What's new shows once after sign-in, then not again", async ({ page }) => {
  await signIn(page, ANALYST, '/', { whatsNew: true });
  const dialog = page.getByRole('dialog', { name: "What's new in EasyBI" });
  await expect(dialog).toBeVisible();
  await expect(dialog.getByRole('button', { name: 'Get started' })).toBeFocused();
  await dialog.getByRole('button', { name: 'Get started' }).click();
  await expect(dialog).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole('navigation', { name: 'Main' })).toBeVisible();
  await expect(page.locator('[data-test="whats-new"]')).toHaveCount(0);
  // Still reachable from Help.
  await page.locator('[data-rail="help"]').click();
  await page.getByRole('menuitem', { name: /What's new/ }).click();
  await expect(dialog).toBeVisible();
});
