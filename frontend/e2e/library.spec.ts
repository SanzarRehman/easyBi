import { expect, test } from '@playwright/test';
import { ANALYST, signIn } from './support';

test('library: tabs and type filters live in the URL, the layout choice is remembered', async ({ page }) => {
  await signIn(page, ANALYST);
  await page.goto('/library');
  await expect(page.getByRole('heading', { level: 1, name: 'Library' })).toBeVisible();
  await expect(page.getByRole('tab', { name: 'Recent' })).toHaveAttribute('aria-selected', 'true');

  await page.getByRole('tab', { name: 'All' }).click();
  await expect(page).toHaveURL(/tab=all/);
  await expect(page.getByRole('tabpanel')).toHaveAttribute('id', 'lib-panel-all');

  await page.getByRole('group', { name: 'Show' }).getByRole('button', { name: 'Reports' }).click();
  await expect(page).toHaveURL(/type=report/);
  await expect(page.getByRole('group', { name: 'Show' }).getByRole('button', { name: 'Reports' })).toHaveAttribute('aria-pressed', 'true');
  // Every card shown is a report (or nothing matches).
  const cards = page.locator('eb-library-card article');
  await expect(page.locator('eb-library-card article:not([data-type="REPORT"])')).toHaveCount(0);

  await page.getByRole('button', { name: 'List', exact: true }).click();
  // The choice is saved when the page has re-rendered; reload only after that.
  await expect(page.getByRole('button', { name: 'List', exact: true })).toHaveAttribute('aria-pressed', 'true');
  await page.reload();
  await expect(page.getByRole('button', { name: 'List', exact: true })).toHaveAttribute('aria-pressed', 'true');
  await expect(cards).toHaveCount(0); // rows, not cards
  await page.getByRole('button', { name: 'Cards', exact: true }).click();

  // An unknown tab falls back to Recent.
  await page.goto('/library?tab=nope');
  await expect(page.getByRole('tab', { name: 'Recent' })).toHaveAttribute('aria-selected', 'true');
});
