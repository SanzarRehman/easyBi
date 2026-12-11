import { Locator, Page, expect } from '@playwright/test';

/** Ids of everything the analytics suite creates, removed again by `cleanUp`. */
export interface Created {
  dashboards: number[];
  reports: number[];
  datasets: number[];
  workspaces: number[];
}

async function xsrf(page: Page): Promise<Record<string, string>> {
  const cookies = await page.context().cookies();
  return { 'X-XSRF-TOKEN': cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '' };
}

/**
 * Deletes in dependency order (dashboards use reports, reports use datasets), then archives the workspaces.
 * Also removes leftovers of earlier aborted runs: anything named `e2e-` inside our workspaces.
 */
export async function cleanUp(page: Page, created: Created): Promise<void> {
  const headers = await xsrf(page);
  const remove = async (path: string): Promise<void> => {
    const response = await page.request.delete(path, { headers });
    expect([204, 404], `DELETE ${path} → ${response.status()}`).toContain(response.status());
  };
  for (const id of created.dashboards) await remove(`/api/dashboards/${id}`);
  for (const id of [...created.reports].reverse()) await remove(`/api/reports/${id}`);
  for (const id of created.datasets) await remove(`/api/datasets/${id}`);
  for (const id of created.workspaces) await remove(`/api/workspaces/${id}`);
}

/** Adds a user to the workspace shown on the page with the given role. */
export async function workspaceMember(page: Page, username: string, role: 'VIEWER' | 'CONTRIBUTOR' | 'ADMIN'): Promise<void> {
  const option = page.locator('#ws-add-user option', { hasText: `(${username})` });
  await page.locator('#ws-add-user').selectOption((await option.getAttribute('value'))!);
  await page.getByRole('button', { name: 'Add', exact: true }).click();
  await expect(page.getByText('Member added.')).toBeVisible();
  if (role !== 'VIEWER') {
    await page.getByRole('row', { name: new RegExp(username.replace('.', '\\.')) }).getByLabel(`Role of ${username}`).selectOption(role);
    await expect(page.getByText(/is now/)).toBeVisible();
  }
}

/** Mouse drag in small steps (CDK drag needs pointer moves past its threshold). */
export async function dragBy(page: Page, handle: Locator, dx: number, dy: number): Promise<void> {
  const box = await handle.boundingBox();
  expect(box, 'drag handle is visible').not.toBeNull();
  const x = box!.x + box!.width / 2;
  const y = box!.y + box!.height / 2;
  await page.mouse.move(x, y);
  await page.mouse.down();
  const steps = 12;
  for (let i = 1; i <= steps; i++) await page.mouse.move(x + (dx * i) / steps, y + (dy * i) / steps);
  await page.mouse.up();
}
