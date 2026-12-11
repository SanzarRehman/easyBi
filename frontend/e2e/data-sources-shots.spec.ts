import { Page, expect, test } from '@playwright/test';
import { CSV_PREVIEW, connectionView, csvFile } from './data-sources-support';
import { ADMIN, signIn } from './support';

/**
 * Light and dark screenshots of the data sources pages, for design review. Runs only when E2E_SHOTS names an output
 * folder: E2E_SHOTS=/tmp/shots npx playwright test e2e/data-sources-shots.spec.ts
 */
const OUT = process.env['E2E_SHOTS'];
test.skip(!OUT, 'set E2E_SHOTS to a folder to take screenshots');

async function shoot(page: Page, name: string): Promise<void> {
  await page.waitForTimeout(300);
  await page.screenshot({ path: `${OUT}/${name}.png`, fullPage: true });
}

for (const theme of ['light', 'dark'] as const) {
  test(`data sources pages (${theme})`, async ({ page }) => {
    await page.addInitScript((t) => window.localStorage.setItem('easybi.theme', t), theme);
    const csv = connectionView({ id: 902, key: 'budgets', name: 'Budgets', type: 'CSV', typeDisplayName: 'CSV file', category: 'FILE', capabilities: ['IMPORT'], config: {}, secretsSet: {} });
    await page.route('**/api/connections/902', (route) => (route.request().method() === 'GET' ? route.fulfill({ json: csv }) : route.fallback()));
    await page.route('**/api/connections/902/files', (route) =>
      route.fulfill({ status: 201, json: { uploadId: 'up-1', fileName: 'Budget 2026.csv', sizeBytes: 64, sheets: null, preview: CSV_PREVIEW, previewError: null } }),
    );

    await signIn(page, ADMIN, '/data/get');
    await expect(page.locator('button.tile').first()).toBeVisible();
    await shoot(page, `get-data-${theme}`);

    await page.locator('button.tile[data-type="POSTGRESQL"]').click();
    await page.locator('#conn-name').fill('Sales warehouse');
    await page.locator('#conn-host').fill('db.example.com');
    await expect(page.locator('#conn-key-hint')).toContainText('sales_warehouse');
    await shoot(page, `wizard-${theme}`);

    await page.goto('/data/connections/902/upload');
    await page.locator('[data-test="dropzone"] input[type="file"]').setInputFiles(csvFile('Budget 2026.csv', 'Region,Amount\nNorth,1\n'));
    await expect(page.locator('#import-preview-heading')).toBeVisible();
    await shoot(page, `csv-import-${theme}`);

    await page.goto('/data/connections');
    await expect(page.locator('[data-test="connection-row"]').first()).toBeVisible();
    await shoot(page, `connections-${theme}`);

    await page.setViewportSize({ width: 390, height: 844 });
    await shoot(page, `connections-phone-${theme}`);
  });
}
