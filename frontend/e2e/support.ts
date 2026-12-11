import { Page, expect } from '@playwright/test';

export const PASSWORD = process.env['E2E_PASSWORD'] ?? 'Password-123!';
export const ADMIN = process.env['E2E_ADMIN'] ?? 'bi.admin';
export const ANALYST = process.env['E2E_ANALYST'] ?? 'north.analyst';

/** Row-policy table and column-policy table used by the suite (Keycloak dev realm + bpa-smoke source). */
export const ROW_TABLE = { schema: 'bpa_final_1', name: 'act_business_calendar', column: 'branch', attribute: 'branch' };
export const COLUMN_TABLE = { schema: 'bpa_final_2', name: 'act_business_calendar', masked: 'name', hidden: 'updated_by' };

/** The sign-in page's single sign-on button ("Continue with single sign-on"). */
export const SSO_BUTTON = /single sign-on/i;

/** Marks this release's one-time "What's new" dialog as seen, so it does not cover the page under test. */
export async function skipWhatsNew(page: Page): Promise<void> {
  await page.addInitScript(() => window.localStorage.setItem('easybi.whatsNew', 'wave4'));
}

/** Signs in through the Keycloak form; ends on an EasyBI page inside the shell. */
export async function signIn(page: Page, username: string, startPath = '/', options: { whatsNew?: boolean } = {}): Promise<void> {
  if (!options.whatsNew) await skipWhatsNew(page);
  await page.goto(startPath);
  await expect(page).toHaveURL(/\/login/);
  await page.getByRole('button', { name: SSO_BUTTON }).click();
  await page.locator('#username').fill(username);
  await page.locator('#password').fill(PASSWORD);
  await page.locator('#kc-login').click();
  await expect(page.getByRole('navigation', { name: 'Main' })).toBeVisible();
}

export async function signOut(page: Page): Promise<void> {
  await page.getByRole('button', { name: /account menu/i }).click();
  await page.getByRole('menuitem', { name: /sign out/i }).click();
  await expect(page).toHaveURL(/\/login/);
}

async function xsrf(page: Page): Promise<string> {
  const cookies = await page.context().cookies();
  return cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
}

interface Policy {
  id: number;
  schema: string;
  table: string;
}

/** Deletes policies the suite creates, so it can run repeatedly (uses the signed-in admin session). */
export async function deleteSuitePolicies(page: Page): Promise<void> {
  const headers = { 'X-XSRF-TOKEN': await xsrf(page) };
  for (const kind of ['row-policies', 'column-policies']) {
    const response = await page.request.get(`/api/access/${kind}`);
    expect(response.ok()).toBeTruthy();
    const policies = (await response.json()) as Policy[];
    for (const p of policies) {
      const ours =
        (p.schema === ROW_TABLE.schema || p.schema === COLUMN_TABLE.schema) && p.table === ROW_TABLE.name;
      if (ours) {
        const deleted = await page.request.delete(`/api/access/${kind}/${p.id}`, { headers });
        expect(deleted.status()).toBe(204);
      }
    }
  }
}

/** Picks a table in an <eb-table-picker> by typing its name and choosing the schema-qualified option. */
export async function pickTable(page: Page, inputSelector: string, schema: string, name: string): Promise<void> {
  const input = page.locator(inputSelector);
  await input.fill(name);
  const option = page.getByRole('option', { name: new RegExp(`^${schema}\\.${name}\\b`) });
  await expect(option).toBeVisible();
  await option.click();
}
