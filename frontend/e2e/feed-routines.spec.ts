import { Page, expect, test } from '@playwright/test';
import { ADMIN, PASSWORD } from './support';

/**
 * Feed, follow and routines against the real backend as bi.admin. Demo data is never changed: routine 1, the
 * follows of reports 14 and 16, dashboard 7 and space 16 stay as they are; report 15's follow state is put back.
 * The suite's own routine is named e2e-routine-<time> and deleted, also after a failure.
 */
test.describe.configure({ mode: 'serial' });

const ROUTINE = `e2e-routine-${Date.now()}`;
const FOLLOW_REPORT = 15;

/** Signs in through Keycloak; skips the one-time "What's new" dialog. */
async function signInAdmin(page: Page, startPath = '/'): Promise<void> {
  await page.addInitScript(() => localStorage.setItem('easybi.whatsNew', 'wave4'));
  await page.goto(startPath);
  await expect(page).toHaveURL(/\/login/);
  await page.getByRole('button', { name: /single sign-on/i }).click();
  await page.locator('#username').fill(ADMIN);
  await page.locator('#password').fill(PASSWORD);
  await page.locator('#kc-login').click();
  await expect(page.getByRole('navigation', { name: 'Main' })).toBeVisible();
}

async function xsrf(page: Page): Promise<Record<string, string>> {
  const cookies = await page.context().cookies();
  return { 'X-XSRF-TOKEN': cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '' };
}

async function unreadCount(page: Page): Promise<number> {
  const response = await page.request.get('/api/feed/unread-count');
  expect(response.ok()).toBeTruthy();
  return ((await response.json()) as { count: number }).count;
}

async function isFollowing(page: Page, reportId: number): Promise<boolean> {
  const response = await page.request.get('/api/follows');
  expect(response.ok()).toBeTruthy();
  return ((await response.json()) as { reportId: number }[]).some((f) => f.reportId === reportId);
}

/** Deletes this suite's routines (never the demo routine). */
async function deleteSuiteRoutines(page: Page): Promise<void> {
  const response = await page.request.get('/api/routines');
  if (!response.ok()) return;
  const headers = await xsrf(page);
  for (const r of (await response.json()) as { id: number; name: string }[]) {
    if (r.name.startsWith('e2e-routine-') && r.id !== 1) {
      await page.request.delete(`/api/routines/${r.id}`, { headers });
    }
  }
}

test.describe('feed, follows and routines', () => {
  let page: Page;
  let followedBefore: boolean | null = null;

  test.beforeAll(async ({ browser }) => {
    page = await browser.newPage();
    await signInAdmin(page);
  });

  test.afterAll(async () => {
    await deleteSuiteRoutines(page);
    if (followedBefore !== null && (await isFollowing(page, FOLLOW_REPORT)) !== followedBefore) {
      const url = `/api/follows/reports/${FOLLOW_REPORT}`;
      const headers = await xsrf(page);
      await (followedBefore ? page.request.put(url, { headers }) : page.request.delete(url, { headers }));
    }
    await page.close();
  });

  test('routines: create with a condition, run now, history, pause, delete', async () => {
    await page.goto('/routines');
    await expect(page.getByRole('heading', { level: 1, name: 'Routines' })).toBeVisible();
    await expect(page.getByRole('heading', { level: 2, name: 'Open tasks check' })).toBeVisible();

    await page.getByRole('button', { name: 'New routine' }).first().click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByRole('heading', { name: 'New routine' })).toBeVisible();
    const report = dialog.getByLabel('Report');
    await expect(report.locator('option', { hasText: 'Total open tasks' })).toHaveCount(1);
    const label = (await report.locator('option', { hasText: 'Total open tasks' }).textContent())!.trim();
    await report.selectOption({ label });
    await dialog.getByLabel('Name').fill(ROUTINE);
    await dialog.getByLabel('Repeat').selectOption({ label: 'Every week' });
    await dialog.getByLabel('On', { exact: true }).selectOption({ label: 'Friday' });
    await dialog.getByLabel('At', { exact: true }).fill('07:30');
    await dialog.getByLabel('Time zone').fill('Europe/Berlin');
    await expect(dialog.getByText('Weekly on Friday at 07:30 (Europe/Berlin)')).toBeVisible();
    await dialog.getByLabel('Only alert me when a condition is met').check();
    const measure = dialog.getByLabel('Measure');
    await expect(measure.locator('option', { hasText: 'Row Count' })).toHaveCount(1);
    await measure.selectOption({ label: 'Row Count' });
    await dialog.getByLabel('Alert when it').selectOption({ label: 'is above' });
    await dialog.getByLabel('Value').fill('1');
    await dialog.getByRole('button', { name: 'Create routine' }).click();
    await expect(page.getByText(`“${ROUTINE}” created.`)).toBeVisible();

    const card = page.locator('[data-test="routine-card"]', { has: page.getByRole('heading', { name: ROUTINE }) });
    await expect(card).toContainText('Weekly on Friday at 07:30 (Europe/Berlin)');
    await expect(card).toContainText('Row count above 1');
    await expect(card).toContainText('Not run yet');

    // Run now: 45 open tasks > 1, so the condition is met and an alert lands in the feed.
    const unreadBefore = await unreadCount(page);
    await card.getByRole('button', { name: 'Run now' }).click();
    await expect(page.getByText(/Condition met: the value is \d+/)).toBeVisible();
    await expect(card).toContainText('Succeeded');
    await expect.poll(() => unreadCount(page)).toBe(unreadBefore + 1);

    // History drawer
    await card.getByRole('button', { name: 'History' }).click();
    const drawer = page.getByRole('dialog', { name: 'Run history' });
    await expect(drawer).toBeVisible();
    await expect(drawer).toContainText(ROUTINE);
    await expect(drawer.locator('[data-test="routine-run"]')).toHaveCount(1);
    await expect(drawer.locator('[data-test="routine-run"]').first()).toContainText('Condition met');
    await page.keyboard.press('Escape');
    await expect(drawer).toHaveCount(0);
    await expect(card.getByRole('button', { name: 'History' })).toBeFocused();

    // Pause and resume
    const toggle = card.getByRole('switch');
    await expect(toggle).toBeChecked();
    await toggle.click();
    await expect(page.getByText(`“${ROUTINE}” is paused.`)).toBeVisible();
    await expect(toggle).not.toBeChecked();
    await toggle.click();
    await expect(page.getByText(`“${ROUTINE}” is on.`)).toBeVisible();
    await expect(toggle).toBeChecked();

    // Edit: drop the condition
    await card.getByRole('button', { name: 'Edit' }).click();
    await expect(dialog.getByRole('heading', { name: 'Edit routine' })).toBeVisible();
    await dialog.getByLabel('Only alert me when a condition is met').uncheck();
    await dialog.getByRole('button', { name: 'Save changes' }).click();
    await expect(page.getByText(`“${ROUTINE}” saved.`)).toBeVisible();
    await expect(card).toContainText('No condition');

    // Delete
    await card.getByRole('button', { name: 'Delete' }).click();
    await page.getByRole('alertdialog').getByRole('button', { name: 'Delete routine' }).click();
    await expect(page.getByText(`“${ROUTINE}” deleted.`)).toBeVisible();
    await expect(page.getByRole('heading', { name: ROUTINE })).toHaveCount(0);
    await expect(page.getByRole('heading', { level: 2, name: 'Open tasks check' })).toBeVisible();
  });

  test('routines: ?open= shows the history of the demo routine', async () => {
    await page.goto('/routines?open=1');
    const drawer = page.getByRole('dialog', { name: 'Run history' });
    await expect(drawer).toContainText('Open tasks check');
    await drawer.getByRole('button', { name: 'Close' }).click();
    await expect(drawer).toHaveCount(0);
    await expect(page).toHaveURL(/\/routines$/);
  });

  test('feed: demo items, unread filter, mark one read, refresh', async () => {
    await page.goto('/feed');
    await expect(page.getByRole('heading', { level: 1, name: 'Feed' })).toBeVisible();
    const items = page.locator('[data-test="feed-item"]');
    await expect(items.filter({ hasText: 'Your daily briefing' }).first()).toBeVisible();
    await expect(items.filter({ hasText: 'Open tasks check: Row Count is' }).first()).toBeVisible();
    // Any line: the briefing is made once a day, so an earlier run's e2e routine may be listed first.
    await expect(page.locator('[data-type="DAILY_BRIEFING"] li', { hasText: 'Open tasks check' }).first()).toBeVisible();

    // The routine run above left at least one unread item.
    await page.getByRole('button', { name: /^Unread/ }).click();
    await expect(page.getByRole('button', { name: /^Unread/ })).toHaveAttribute('aria-pressed', 'true');
    const before = await unreadCount(page);
    expect(before).toBeGreaterThan(0);
    const first = items.first();
    await expect(first).toHaveClass(/unread/);
    await first.getByRole('button', { name: 'Mark as read' }).click();
    await expect(first).not.toHaveClass(/unread/);
    await expect.poll(() => unreadCount(page)).toBe(before - 1);
    const railBadge = page.locator('[data-test="rail-badge-feed"]');
    if ((await railBadge.count()) > 0 && before - 1 > 0) {
      await expect(railBadge).toContainText(String(before - 1));
    }

    await page.getByRole('button', { name: 'All', exact: true }).click();
    await page.getByRole('button', { name: 'Refresh my feed' }).click();
    // Either it checks now or the server asks to wait (once per five minutes).
    await expect(page.getByText(/Checked \d+ reports?|try again in/i).first()).toBeVisible();
  });

  test('report: follow and unfollow, then put the original state back', async () => {
    followedBefore = await isFollowing(page, FOLLOW_REPORT);
    await page.goto(`/reports/${FOLLOW_REPORT}`);
    const follow = page.locator('[data-test="follow-report"]');
    await expect(follow).toHaveAttribute('aria-pressed', String(followedBefore));

    await follow.click();
    if (followedBefore) {
      await expect(page.getByText('Unfollowed')).toBeVisible();
    } else {
      await expect(page.getByText("You'll see changes to this report in your feed.")).toBeVisible();
    }
    await expect(follow).toHaveAttribute('aria-pressed', String(!followedBefore));
    await expect.poll(() => isFollowing(page, FOLLOW_REPORT)).toBe(!followedBefore);

    await follow.click();
    await expect(follow).toHaveAttribute('aria-pressed', String(followedBefore));
    await expect.poll(() => isFollowing(page, FOLLOW_REPORT)).toBe(followedBefore);

    // The demo follows are untouched.
    expect(await isFollowing(page, 14)).toBeTruthy();
    expect(await isFollowing(page, 16)).toBeTruthy();
  });
});
