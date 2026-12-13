import { expect, test } from '@playwright/test';
import { ADMIN, ANALYST, ROW_TABLE, signIn } from './support';

/**
 * The guided "Set up data" flow against the real backend (read only: nothing is scanned, prepared or saved). The
 * admin opens it from the Data section, picks a connection and the dev schema, and sees the seven steps with their
 * states, one of them marked as next; entry points on the Connections list and the Knowledge page lead to it.
 * Analysts cannot open it.
 */
const STEPS = ['CONNECT', 'SCAN', 'DESCRIBE', 'REVIEW', 'RELATIONSHIPS', 'TERMS', 'READY'];
const SCHEMA = ROW_TABLE.schema;

test('an admin follows a connection from the overview to its steps', async ({ page }) => {
  await signIn(page, ADMIN, '/catalog');
  await page.locator('[data-rail="data"]').click();
  await page.getByRole('link', { name: 'Set up data' }).click();
  await expect(page).toHaveURL(/\/setup$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Set up data' })).toBeVisible();

  const card = page.locator('[data-test="setup-connection"]').filter({ has: page.locator('[data-test="setup-schema"]', { hasText: SCHEMA }) }).first();
  await expect(card).toBeVisible();
  await card.locator('[data-test="setup-open"]').click();
  await expect(page).toHaveURL(/\/setup\/\d+$/);
  await expect(page.locator('[data-test="setup-summary"]')).toBeVisible();

  const schemaPicker = page.locator('[data-test="setup-schema-picker"]');
  const value = await schemaPicker.locator('option', { hasText: new RegExp(`^${SCHEMA} \\(`) }).getAttribute('value');
  await schemaPicker.selectOption(value!);
  await expect(page).toHaveURL(/\/setup\/\d+\/\d+$/);
  await expect(page.locator('[data-test="setup-summary"]')).toContainText(SCHEMA);
  await expect(page.locator('[data-test="setup-progress"]')).toContainText(/\d+ of \d+ required steps done/);

  const steps = page.locator('[data-test="setup-step"]');
  await expect(steps).toHaveCount(STEPS.length);
  for (const [i, id] of STEPS.entries()) {
    await expect(steps.nth(i)).toHaveAttribute('data-step', id);
    await expect(steps.nth(i)).toHaveAttribute('data-state', /^(DONE|IN_PROGRESS|ATTENTION|NOT_STARTED|UNAVAILABLE)$/);
  }
  await expect(page.locator('.step--next')).toHaveCount(1);
  // The dev schema is scanned: the catalog step is done and counts its tables.
  await expect(steps.nth(1)).toHaveAttribute('data-state', 'DONE');
  await expect(steps.nth(1).locator('[data-test="step-counts"]')).toContainText('Tables');

  // The Review step links into the inbox filtered to the schema.
  const review = steps.nth(3);
  const inbox = review.getByRole('link', { name: 'Open review inbox' });
  if (await inbox.count()) {
    await inbox.click();
    await expect(page).toHaveURL(/\/knowledge\?tab=inbox&schema=\d+/);
    await page.goBack();
    await expect(page.locator('[data-test="setup-step"]')).toHaveCount(STEPS.length);
  }
});

test('the Connections list and the Knowledge page lead to the flow', async ({ page }) => {
  await signIn(page, ADMIN, '/data/connections');
  const setUp = page.locator('[data-test="row-setup"]').first();
  await expect(setUp).toBeVisible();
  await setUp.click();
  await expect(page).toHaveURL(/\/setup\/\d+$/);
  await expect(page.locator('[data-test="setup-step"]')).toHaveCount(STEPS.length);

  await page.goto('/knowledge');
  await page.locator('[data-test="schema"]').selectOption({ label: SCHEMA });
  await page.locator('[data-test="knowledge-setup"]').click();
  // /setup?schema=ID opens the connection that holds the schema.
  await expect(page).toHaveURL(/\/setup\/\d+\/\d+$/);
  await expect(page.locator('[data-test="setup-summary"]')).toContainText(SCHEMA);
});

test('analysts cannot open the setup flow', async ({ page }) => {
  await signIn(page, ANALYST);
  await page.goto('/setup');
  await expect(page).toHaveURL(/\/denied/);
});
