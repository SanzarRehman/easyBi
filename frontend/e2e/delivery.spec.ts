import { Page, expect, test } from '@playwright/test';
import { ADMIN, signIn } from './support';

/**
 * Export and email delivery against the real backend as bi.admin: Excel and PNG downloads of a report, the
 * Subscribe dialog, "My subscriptions" on the Routines page and Admin → Email settings. Uses the first published
 * report the admin can open. The suite's subscriptions are named e2e-sub-<time> and deleted afterwards. Email
 * settings are only read (never saved), so the environment (Mailpit in dev) stays in charge.
 */
test.describe.configure({ mode: 'serial' });

const NAME = `e2e-sub-${Date.now()}`;

async function xsrf(page: Page): Promise<Record<string, string>> {
  const cookies = await page.context().cookies();
  return { 'X-XSRF-TOKEN': cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '' };
}

async function firstReport(page: Page): Promise<number | null> {
  const response = await page.request.get('/api/reports');
  if (!response.ok()) return null;
  const list = (await response.json()) as { id: number; publishedVersionNo: number | null }[];
  return list.find((r) => r.publishedVersionNo !== null)?.id ?? list[0]?.id ?? null;
}

async function deleteSuiteSubscriptions(page: Page): Promise<void> {
  const response = await page.request.get('/api/subscriptions');
  if (!response.ok()) return;
  const headers = await xsrf(page);
  for (const s of (await response.json()) as { id: number; name: string; owned: boolean }[]) {
    if (s.owned && s.name.startsWith('e2e-sub-')) await page.request.delete(`/api/subscriptions/${s.id}`, { headers });
  }
}

test.describe('export and email delivery', () => {
  let page: Page;
  let reportId: number | null = null;

  test.beforeAll(async ({ browser }) => {
    page = await browser.newPage();
    await signIn(page, ADMIN);
    reportId = await firstReport(page);
  });

  test.afterAll(async () => {
    await deleteSuiteSubscriptions(page);
    await page.close();
  });

  test('a report downloads as Excel and PNG', async () => {
    test.skip(reportId === null, 'no report to export');
    await page.goto(`/reports/${reportId}`);
    await expect(page.locator('.visual-card')).toBeVisible();
    await page.getByRole('button', { name: 'Export', exact: true }).click();
    const excel = page.waitForEvent('download');
    await page.getByRole('menuitem', { name: 'Excel (.xlsx)' }).click();
    expect((await excel).suggestedFilename()).toMatch(/\.xlsx$/);
    await page.getByRole('button', { name: 'Export', exact: true }).click();
    const png = page.waitForEvent('download');
    await page.getByRole('menuitem', { name: 'PNG image' }).click();
    expect((await png).suggestedFilename()).toMatch(/\.png$/);
  });

  test('subscribing shows up under Routines, My subscriptions', async () => {
    test.skip(reportId === null, 'no report to subscribe to');
    await page.goto(`/reports/${reportId}`);
    await page.getByRole('button', { name: 'Subscribe' }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByRole('heading', { name: 'Subscribe' })).toBeVisible();
    await dialog.getByLabel('Email subject').fill(NAME);
    await dialog.getByLabel('Repeat').selectOption({ label: 'Every month' });
    await expect(dialog.locator('[data-test=schedule-preview]')).toContainText('Monthly on the 1st');
    await dialog.getByRole('button', { name: 'Subscribe' }).click();
    await expect(dialog).toBeHidden();
    await page.goto('/routines?tab=subscriptions');
    const card = page.locator('[data-test=subscription-card]', { hasText: NAME });
    await expect(card).toBeVisible();
    await card.getByRole('button', { name: 'Pause' }).click();
    await expect(card.getByText('Paused').first()).toBeVisible();
  });

  test('Admin → Email settings shows the SMTP server without the password', async () => {
    await page.goto('/admin/mail-settings');
    await expect(page.getByRole('heading', { name: 'SMTP server' })).toBeVisible();
    await expect(page.locator('[data-test=mail-state]')).toBeVisible();
    await expect(page.locator('[data-test=password-input]')).toHaveCount(0);
  });
});
