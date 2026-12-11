import { expect, test } from '@playwright/test';
import { CSV_PREVIEW, E2E_PREFIX, connectionView, csvFile, deleteE2eConnections, importRun, mockJson } from './data-sources-support';
import { ADMIN, ANALYST, signIn } from './support';

/**
 * Data sources: Get data gallery, connection wizard, file import and the connections list. The first tests mock the
 * connection writes (no external database or file store needed); the last ones run against the real backend.
 */

test.describe('data sources (mocked writes)', () => {
  test('gallery → PostgreSQL → test → save → scan', async ({ page }) => {
    const tests = await mockJson(page, 'POST', '**/api/connections/test', () => ({
      json: { ok: true, millis: 38, message: null, serverVersion: 'PostgreSQL 16.4' },
    }));
    const creates = await mockJson(page, 'POST', /\/api\/connections$/, () => ({ status: 201, json: connectionView() }));
    const scans = await mockJson(page, 'POST', '**/api/connections/901/scan', () => ({ status: 202, json: { id: 77 } }));

    await signIn(page, ADMIN, '/data/get');
    await expect(page.getByRole('heading', { name: 'Get data' })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Databases' })).toBeVisible();
    await page.locator('#get-data-search').fill('postgres');
    await expect(page.locator('button.tile')).toHaveCount(1);
    await page.locator('button.tile[data-type="POSTGRESQL"]').click();

    await expect(page).toHaveURL(/\/data\/connections\/new\/POSTGRESQL/);
    await expect(page.getByRole('heading', { name: 'Connect to PostgreSQL' })).toBeVisible();
    await page.locator('#conn-name').fill('E2E Sales');
    await expect(page.locator('#conn-key-hint')).toContainText('e2e_sales');
    await page.locator('#conn-host').fill('db.example.com');
    await page.locator('#conn-database').fill('sales');
    await page.locator('#conn-username').fill('bi_reader');
    await page.locator('#conn-password').fill('s3cret');

    await page.locator('[data-test="test-connection"]').click();
    await expect(page.locator('[data-test="test-ok"]')).toContainText('38 ms');
    await expect(page.locator('[data-test="test-ok"]')).toContainText('PostgreSQL 16.4');
    expect(tests[0]).toMatchObject({ type: 'POSTGRESQL', config: { host: 'db.example.com', database: 'sales', username: 'bi_reader', port: 5432 }, secrets: { password: 's3cret' } });
    expect(JSON.stringify((tests[0] as { config: unknown }).config)).not.toContain('s3cret');

    await page.locator('[data-test="save-connection"]').click();
    await expect(page.locator('#wizard-load-heading')).toContainText('“E2E Sales” is connected');
    expect(creates[0]).toMatchObject({ name: 'E2E Sales', type: 'POSTGRESQL', secrets: { password: 's3cret' } });
    await page.getByRole('button', { name: /Scan tables now/ }).click();
    await expect(page.getByRole('link', { name: /Follow the scan/ })).toHaveAttribute('href', '/scans?connectionId=901');
    expect(scans).toHaveLength(1);
  });

  test('CSV upload → preview → column overrides → import → result', async ({ page }) => {
    const csv = connectionView({ id: 902, key: 'e2e_budgets', name: 'E2E Budgets', type: 'CSV', typeDisplayName: 'CSV file', category: 'FILE', capabilities: ['IMPORT'], config: {}, secretsSet: {} });
    await page.route('**/api/connections/902', (route) => (route.request().method() === 'GET' ? route.fulfill({ json: csv }) : route.fallback()));
    await page.route('**/api/connections/902/files', (route) =>
      route.fulfill({ status: 201, json: { uploadId: 'up-1', fileName: 'Budget 2026.csv', sizeBytes: 64, sheets: null, preview: CSV_PREVIEW, previewError: null } }),
    );
    const previews = await mockJson(page, 'POST', '**/api/connections/902/files/up-1/preview', () => ({ json: { ...CSV_PREVIEW, detected: { delimiter: ';', encoding: 'UTF-8' } } }));
    const imports = await mockJson(page, 'POST', '**/api/connections/902/files/up-1/import', () => ({ status: 202, json: importRun() }));
    let polls = 0;
    await page.route('**/api/connections/902/runs/31', (route) => {
      polls++;
      return route.fulfill({ json: polls < 2 ? importRun() : importRun({ status: 'SUCCEEDED', rowsLoaded: 2, millis: 840 }) });
    });
    await page.route('**/api/connections/902/tables/budget_2026', (route) =>
      route.fulfill({ json: { id: 1, tableName: 'budget_2026', sourceKind: 'CSV', catalogTableId: null, columns: [], schedule: null } }),
    );

    await signIn(page, ADMIN, '/data/connections/902/upload?wizard=1');
    await expect(page.getByRole('heading', { name: 'Upload a file' })).toBeVisible();
    await page.locator('[data-test="dropzone"] input[type="file"]').setInputFiles(csvFile('Budget 2026.csv', 'Region,Amount,Booked on\nNorth,12.5,2026-02-01\nSouth,7,2026-02-02\n'));

    await expect(page.locator('#import-preview-heading')).toBeVisible();
    await expect(page.locator('eb-preview-table tbody tr')).toHaveCount(2);
    await expect(page.locator('#import-table')).toHaveValue('budget_2026');

    await page.locator('#opt-delimiter').selectOption(';');
    await expect(page.getByText('Detected: delimiter “;”')).toBeVisible();
    expect(previews.at(-1)).toMatchObject({ options: { delimiter: ';' } });

    await page.locator('#import-col-name-0').fill('area');
    await page.getByLabel('Type of Amount').selectOption('INTEGER');
    await page.locator('#import-col-keep-2').uncheck();
    await page.locator('[data-test="start-import"]').click();

    await expect(page.locator('eb-run-progress [data-status="SUCCEEDED"]')).toContainText('Loaded 2 rows into “budget_2026”');
    await expect(page.getByRole('link', { name: 'Open the catalog' })).toHaveAttribute('href', '/catalog?connectionId=902');
    expect(imports[0]).toMatchObject({
      tableName: 'budget_2026',
      columns: [
        { sourceName: 'Region', name: 'area' },
        { sourceName: 'Amount', type: 'INTEGER' },
        { sourceName: 'Booked on', skip: true },
      ],
    });
  });

  test('connections list: test, disable and delete with the typed name', async ({ page }) => {
    let list = [
      connectionView({ datasetCount: 2 }),
      connectionView({ id: 1, key: 'primary', name: 'Main database', origin: 'PROPERTIES', editable: false, tableCount: 4264, datasetCount: 1 }),
    ];
    await page.route(/\/api\/connections$/, (route) => (route.request().method() === 'GET' ? route.fulfill({ json: list }) : route.fallback()));
    await mockJson(page, 'POST', '**/api/connections/901/test', () => ({ json: { ok: false, millis: 3, message: 'Connection refused', serverVersion: null } }));
    const updates = await mockJson(page, 'PUT', '**/api/connections/901', () => ({ json: connectionView({ status: 'DISABLED', datasetCount: 2 }) }));
    const deletes: string[] = [];
    await page.route(/\/api\/connections\/901(\?.*)?$/, (route) => {
      if (route.request().method() !== 'DELETE') return route.fallback();
      deletes.push(route.request().url());
      list = list.filter((c) => c['id'] !== 901);
      return route.fulfill({ status: 204 });
    });

    await signIn(page, ADMIN, '/data/connections');
    const row = page.locator('[data-test="connection-row"][data-key="e2e_sales"]');
    await expect(row).toBeVisible();
    await expect(page.locator('[data-test="connection-row"][data-key="primary"]')).toContainText('Defined in server configuration');

    await row.locator('[data-test="row-test"]').click();
    await expect(row).toContainText('Failed');
    await expect(page.getByText('Connection refused').first()).toBeVisible();

    await row.locator('[data-test="row-menu"]').click();
    await page.getByRole('menuitem', { name: /Disable/ }).click();
    await expect(row).toContainText('Disabled');
    expect(updates[0]).toEqual({ status: 'DISABLED' });

    await row.locator('[data-test="row-menu"]').click();
    await page.getByRole('menuitem', { name: /Delete/ }).click();
    const dialog = page.getByRole('alertdialog');
    await expect(dialog.locator('[data-test="delete-in-use"]')).toContainText('2 datasets use this connection');
    await expect(dialog.locator('[data-test="confirm-delete"]')).toBeDisabled();
    await dialog.locator('#delete-conn-confirm').fill('E2E Sales');
    await dialog.locator('[data-test="confirm-delete"]').click();
    await expect(row).toHaveCount(0);
    expect(deletes[0]).toContain('force=true');
  });
});

test.describe('data sources (real backend)', () => {
  test.afterEach(async ({ page }) => deleteE2eConnections(page));

  test('CSV: create, upload, preview, import, then the table is in the catalog', async ({ page }) => {
    test.setTimeout(120_000);
    const name = `${E2E_PREFIX}Budgets ${Date.now() % 100000}`;
    await signIn(page, ADMIN, '/data/get');
    await deleteE2eConnections(page);
    await page.locator('button.tile[data-type="CSV"]').click();
    await page.locator('#conn-name').fill(name);
    await page.locator('[data-test="save-connection"]').click();

    await expect(page).toHaveURL(/\/data\/connections\/\d+\/upload\?wizard=1/);
    await page.locator('[data-test="dropzone"] input[type="file"]').setInputFiles(
      csvFile('e2e regions.csv', 'Region;Amount;Booked on\nNorth;12.5;2026-02-01\nSouth;7;2026-02-02\nEast;3.25;2026-02-03\n'),
    );
    await expect(page.locator('eb-preview-table tbody tr')).toHaveCount(3);
    await expect(page.locator('#import-table')).toHaveValue('e2e_regions');
    await page.locator('#import-col-name-1').fill('amount_eur');
    await page.locator('[data-test="start-import"]').click();

    await expect(page.locator('eb-run-progress [data-status="SUCCEEDED"]')).toContainText('Loaded 3 rows into “e2e_regions”', { timeout: 60_000 });
    const catalogLink = page.locator('eb-run-progress a').filter({ hasText: /Open (in|the) catalog/ });
    await catalogLink.click();
    await expect(page).toHaveURL(/\/catalog/);
    if (/\/catalog\/tables\/\d+/.test(page.url())) {
      await expect(page.getByText('e2e_regions').first()).toBeVisible();
      await expect(page.getByText('amount_eur').first()).toBeVisible();
    } else {
      // The catalog scan of the new table may still be running: the connection's catalog view lists it once done.
      await expect(async () => {
        await page.reload();
        await expect(page.getByText(/conn_e2e_budgets/).first()).toBeVisible({ timeout: 3_000 });
      }).toPass({ timeout: 30_000 });
    }

    await page.goto('/data/connections');
    const row = page.locator('[data-test="connection-row"]').filter({ hasText: name });
    await expect(row).toBeVisible();
    await row.getByRole('link', { name }).click();
    await page.getByRole('tab', { name: /Imported tables/ }).click();
    await expect(page.locator('[data-test="imported-table"][data-table="e2e_regions"]')).toContainText('3');
    await page.getByRole('tab', { name: /Run history/ }).click();
    await expect(page.locator('[data-test="run-row"]').first()).toContainText('Succeeded');
  });

  test('the server-defined source is listed, locked and browsable in the catalog', async ({ page }) => {
    await signIn(page, ADMIN, '/data/connections');
    const row = page.locator('[data-test="connection-row"][data-key="primary"]');
    await expect(row).toContainText('Defined in server configuration');
    await row.getByRole('link').first().click();
    await expect(page.getByRole('link', { name: /Browse in catalog/ })).toHaveAttribute('href', /\/catalog\?connectionId=1/);
    await expect(page.locator('[data-test="detail-delete"]')).toHaveCount(0);
  });

  test('analysts do not see data sources and cannot open them', async ({ page }) => {
    await signIn(page, ANALYST, '/');
    await page.goto('/data/connections');
    await expect(page).not.toHaveURL(/\/data\/connections/);
  });
});
