import { Page, expect, test } from '@playwright/test';
import { GlossaryCreated, cleanUpGlossary } from './glossary-support';
import { ADMIN, ROW_TABLE, signIn } from './support';

/**
 * Business glossary against the real backend. The admin acts as steward: creates a domain and a term, submits and
 * approves it, adds a synonym and a table mapping, and finds the term chip on the catalog table page and in catalog
 * search. Viewers never see the glossary. What the suite creates is named `E2E …` and cleaned up in afterAll
 * (approved terms cannot be deleted, so they end up deprecated and outside any domain).
 */
const VIEWER = process.env['E2E_VIEWER'] ?? 'south.viewer';
const stamp = Date.now();
const names = { domain: `E2E domain ${stamp}`, term: `E2E Margin ${stamp}`, synonym: `e2e gross take ${stamp}` };
const created: GlossaryCreated = { terms: [], domains: [] };

test.describe.configure({ mode: 'serial' });

test.afterAll(async ({ browser }) => {
  const page = await browser.newPage();
  try {
    await signIn(page, ADMIN);
    await cleanUpGlossary(page, created);
  } finally {
    await page.close();
  }
});

const status = (page: Page) => page.locator('h1 + .badges [data-test="term-status"]');

async function confirmAction(page: Page, action: string, comment?: string): Promise<void> {
  await page.locator(`[data-action="${action}"]`).click();
  const dialog = page.getByRole('dialog');
  if (comment) await dialog.getByLabel(/Comment/).fill(comment);
  await dialog.locator('[data-test="confirm-action"]').click();
  await expect(dialog).toBeHidden();
}

test('a steward defines, reviews and maps a term; it shows on the catalog table and in search', async ({ page }) => {
  await signIn(page, ADMIN, '/glossary');
  await expect(page.locator('[data-rail="glossary"]')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Business glossary' })).toBeVisible();

  // Domain
  const domainResponse = page.waitForResponse((r) => r.url().endsWith('/api/glossary/domains') && r.request().method() === 'POST');
  await page.locator('[data-test="new-domain"]').click();
  await page.getByRole('dialog').getByLabel('Name', { exact: true }).fill(names.domain);
  await page.getByRole('dialog').getByRole('button', { name: 'Create domain' }).click();
  created.domains.push(((await (await domainResponse).json()) as { id: number }).id);
  await expect(page.getByRole('navigation', { name: 'Domains' }).getByRole('button', { name: new RegExp(`^${names.domain}`) })).toBeVisible();

  // Term
  await page.locator('[data-test="new-term"]').click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Name', { exact: true }).fill(names.term);
  await dialog.getByLabel('Definition', { exact: true }).fill('Revenue minus the cost of goods sold, before overheads.');
  await dialog.getByLabel('Domain', { exact: true }).selectOption({ label: names.domain });
  await dialog.getByRole('button', { name: 'Create term' }).click();
  await expect(page).toHaveURL(/\/glossary\/terms\/\d+/);
  created.terms.push(Number(page.url().match(/terms\/(\d+)/)![1]));
  await expect(page.getByRole('heading', { level: 1, name: names.term })).toBeVisible();
  await expect(status(page)).toContainText('Draft');

  // Workflow
  await confirmAction(page, 'submit', 'Ready for review');
  await expect(status(page)).toContainText('In review');
  await expect(page.locator('[data-action]')).toHaveText(['Approve', 'Reject']);
  await confirmAction(page, 'approve');
  await expect(status(page)).toContainText('Approved');

  // Synonym
  await page.getByLabel('New synonym').fill(names.synonym);
  await page.getByRole('button', { name: 'Add', exact: true }).click();
  await expect(page.locator('[data-test="synonym"]')).toContainText([names.synonym]);

  // Mapping to a catalog table
  await page.getByRole('tab', { name: /Mappings/ }).click();
  await page.locator('[data-test="add-mapping"]').click();
  const mapDialog = page.getByRole('dialog');
  await mapDialog.getByLabel('Search the catalog').fill(ROW_TABLE.name);
  await mapDialog.getByRole('option', { name: new RegExp(`^${ROW_TABLE.schema}\\.${ROW_TABLE.name}\\b`) }).click();
  await mapDialog.getByRole('button', { name: 'Add mapping' }).click();
  await expect(mapDialog).toBeHidden();
  const mappingLink = page.locator('[data-test="mapping"] a', { hasText: `${ROW_TABLE.schema}.${ROW_TABLE.name}` });
  await expect(mappingLink).toBeVisible();

  // The chip on the catalog table page, linking back to the term
  await mappingLink.click();
  await expect(page).toHaveURL(/\/catalog\/tables\/\d+/);
  const chip = page.locator('[data-test="term-chip"]', { hasText: names.term });
  await expect(chip).toBeVisible();
  await chip.hover();
  await expect(page.getByRole('tooltip').filter({ hasText: /cost of goods sold/ })).toBeVisible();

  // Catalog search suggests the term
  await page.goto(`/catalog/search?q=${encodeURIComponent(names.term)}`);
  await expect(page.locator('[data-test="search-term"]', { hasText: names.term })).toBeVisible();
  await page.locator('[data-test="search-term"]', { hasText: names.term }).click();
  await expect(page.getByRole('heading', { level: 1, name: names.term })).toBeVisible();

  // The history records every step
  await page.getByRole('tab', { name: 'History' }).click();
  await expect(page.locator('[data-test="version-row"]').first()).toBeVisible();
  await expect(page.getByRole('table', { name: 'Term history' })).toContainText('Submitted for review');
});

test('viewers do not see the glossary', async ({ page }) => {
  await signIn(page, VIEWER);
  await expect(page.locator('[data-rail="glossary"]')).toHaveCount(0);
  await page.goto('/glossary');
  await expect(page).toHaveURL(/\/denied/);
});
