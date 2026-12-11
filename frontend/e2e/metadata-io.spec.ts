import { Page, expect, test } from '@playwright/test';
import { GlossaryCreated, cleanUpGlossary } from './glossary-support';
import { ADMIN, ANALYST, signIn } from './support';

/**
 * Metadata import and export against the real backend. The admin downloads the glossary as XLSX, imports a small
 * generated glossary CSV (dry run → plan with creates → apply), imports the same file again (nothing to change),
 * and the created draft term and domain are deleted through the API in afterAll. Analysts may export but not
 * import; viewers see neither.
 */
const VIEWER = process.env['E2E_VIEWER'] ?? 'south.viewer';
const stamp = Date.now();
const keys = { domain: `e2e_io_domain_${stamp}`, term: `e2e_io_term_${stamp}` };
const created: GlossaryCreated = { terms: [], domains: [] };

const CSV_HEADER = 'record,key,name,description,definition,parent_key,domain_key,owner,certified,synonyms,status,term_key,target_type,connection,schema,table,column,dataset,field';
const csv = [
  CSV_HEADER,
  `DOMAIN,${keys.domain},E2E IO domain ${stamp},Imported by the e2e suite,,,,,,,,,,,,,,,`,
  `TERM,${keys.term},E2E IO term ${stamp},,Imported definition for the e2e suite.,,${keys.domain},,false,e2e alpha ${stamp}|e2e beta ${stamp},,,,,,,,,`,
].join('\n');
const upload = { name: `e2e-glossary-${stamp}.csv`, mimeType: 'text/csv', buffer: Buffer.from(csv + '\n', 'utf-8') };

test.describe.configure({ mode: 'serial' });

/** Finds what the import created by key, so afterAll can remove it (drafts are deleted, then the domain). */
async function collectCreated(page: Page): Promise<void> {
  const domains = (await (await page.request.get('/api/glossary/domains')).json()) as { id: number; key: string }[];
  const domain = domains.find((d) => d.key === keys.domain);
  if (domain && !created.domains.includes(domain.id)) created.domains.push(domain.id);
  const terms = (await (await page.request.get(`/api/glossary/terms?q=${encodeURIComponent(keys.term)}&size=50`)).json()) as { items: { id: number; key: string }[] };
  const term = terms.items.find((t) => t.key === keys.term);
  if (term && !created.terms.includes(term.id)) created.terms.push(term.id);
}

test.afterAll(async ({ browser }) => {
  const page = await browser.newPage();
  try {
    await signIn(page, ADMIN);
    await collectCreated(page);
    await cleanUpGlossary(page, created);
  } finally {
    await page.close();
  }
});

async function dryRun(page: Page): Promise<void> {
  await page.locator('[data-test="import-file-input"]').setInputFiles(upload);
  await expect(page.locator('[data-test="import-file"]')).toContainText(upload.name);
  await page.locator('[data-test="dry-run"]').click();
  await expect(page.locator('[data-test="plan"]')).toBeVisible();
}

test('exports the glossary as an Excel workbook', async ({ page }) => {
  await signIn(page, ADMIN, '/metadata/export');
  await expect(page.getByRole('heading', { level: 1, name: 'Import & export' })).toBeVisible();
  await page.locator('[data-test="glossary-xlsx"]').check();
  const download = page.waitForEvent('download');
  await page.locator('[data-test="export-glossary"]').click();
  expect((await download).suggestedFilename()).toMatch(/\.xlsx$/);
});

test('imports a glossary CSV: dry run, apply, then nothing to change on the same file', async ({ page }) => {
  await signIn(page, ADMIN, '/glossary');
  // The shortcut on the glossary home opens the wizard with the glossary chosen.
  await page.locator('[data-test="metadata-io-menu"]').click();
  await page.locator('[data-test="mio-import"]').click();
  await expect(page).toHaveURL(/\/metadata\/import\?artifact=GLOSSARY/);
  await expect(page.locator('[data-test="artifact-GLOSSARY"] input')).toBeChecked();

  await dryRun(page);
  await expect(page.locator('[data-test="count-CREATE"]')).toContainText('2');
  await expect(page.locator('[data-test="plan-summary"]')).toContainText('2 to create');
  await expect(page.locator('[data-test="plan-row"]')).toHaveCount(2);

  await page.locator('[data-test="apply"]').click();
  await expect(page.locator('[data-test="result-applied"]')).toContainText('2 created');
  await collectCreated(page);
  expect(created.domains.length).toBe(1);
  expect(created.terms.length).toBe(1);

  // The same file again: every row is unchanged and Apply stays disabled.
  await page.locator('[data-test="import-another"]').click();
  await dryRun(page);
  await expect(page.locator('[data-test="nothing-to-change"]')).toContainText('Nothing to change');
  await expect(page.locator('[data-test="count-UNCHANGED"]')).toContainText('2');
  await expect(page.locator('[data-test="apply"]')).toBeDisabled();

  // Both runs are in the history.
  await page.locator('[data-test="tab-history"]').click();
  await expect(page.locator('[data-test="history-row"]').first()).toContainText(upload.name);
});

test('analysts can export but not import; viewers see neither', async ({ page, browser }) => {
  await signIn(page, ANALYST, '/metadata');
  await expect(page).toHaveURL(/\/metadata\/export/);
  await expect(page.locator('[data-test="tab-export"]')).toBeVisible();
  await expect(page.locator('[data-test="tab-import"]')).toHaveCount(0);
  await page.goto('/metadata/import');
  await expect(page).toHaveURL(/\/denied/);
  await page.goto('/glossary');
  await page.locator('[data-test="metadata-io-menu"]').click();
  await expect(page.locator('[data-test="mio-export"]')).toBeVisible();
  await expect(page.locator('[data-test="mio-import"]')).toHaveCount(0);

  const viewer = await browser.newPage();
  try {
    await signIn(viewer, VIEWER, '/metadata');
    await expect(viewer).toHaveURL(/\/denied/);
  } finally {
    await viewer.close();
  }
});
