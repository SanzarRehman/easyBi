import { expect, test } from '@playwright/test';
import { ADMIN, signIn } from './support';

test('admin: create a space with colour and icon, browse its tabs, manage members, edit, star, archive', async ({ page }) => {
  const name = `E2E workspace ${Date.now()}`;
  const renamed = `${name} (renamed)`;
  await signIn(page, ADMIN);
  await page.goto('/workspaces');
  await page.getByRole('button', { name: 'New workspace' }).first().click();
  const create = page.getByRole('dialog');
  await expect(page.locator('#ws-name')).toBeFocused(); // dialog rendered and bound
  await page.locator('#ws-name').fill(name);
  await expect(page.locator('#ws-name')).toHaveValue(name);
  await create.getByRole('group', { name: /Color/ }).getByRole('radio', { name: 'Teal' }).check();
  await create.getByRole('group', { name: /Icon/ }).getByRole('radio', { name: 'Rocket' }).check();
  await page.getByRole('button', { name: 'Create workspace' }).click();

  // The space page: cover with the name, Overview first.
  await expect(page.getByRole('heading', { level: 1, name })).toBeVisible();
  await expect(page.getByRole('tab', { name: /Overview/ })).toHaveAttribute('aria-selected', 'true');
  await expect(page.getByText('Nothing here yet')).toBeVisible();
  await page.getByRole('tab', { name: /Reports/ }).click();
  await expect(page).toHaveURL(/tab=reports/);
  await expect(page.getByText('No reports here yet')).toBeVisible();

  await page.getByRole('tab', { name: /Members/ }).click();
  await expect(page).toHaveURL(/tab=members/);
  await expect(page.getByRole('table', { name: 'Workspace members' })).toContainText('Bina Admin');

  // Add the analyst as a viewer, then promote to contributor.
  await page.locator('#ws-add-user').selectOption({ label: 'Nora North (north.analyst)' });
  await page.getByRole('button', { name: 'Add', exact: true }).click();
  await expect(page.getByText('Member added.')).toBeVisible();
  await expect(page.getByRole('tab', { name: /Members/ })).toContainText('2');
  const row = page.getByRole('row', { name: /north\.analyst/ });
  await row.getByLabel('Role of north.analyst').selectOption('CONTRIBUTOR');
  await expect(page.getByText('Nora North is now contributor.')).toBeVisible();

  // A workspace keeps at least one administrator: the server refuses, the message is shown.
  await page.getByRole('row', { name: /bi\.admin/ }).getByLabel('Role of bi.admin').selectOption('VIEWER');
  await expect(page.getByText('A workspace needs at least one administrator')).toBeVisible();

  await row.getByRole('button', { name: 'Remove north.analyst' }).click();
  await page.getByRole('alertdialog').getByRole('button', { name: 'Remove' }).click();
  await expect(page.getByText('Nora North removed.')).toBeVisible();

  // Edit: the dialog starts from the saved colour and icon.
  await page.getByRole('button', { name: 'Edit space' }).click();
  const edit = page.getByRole('dialog');
  await expect(edit.getByRole('group', { name: /Color/ }).getByRole('radio', { name: 'Teal' })).toBeChecked();
  await expect(edit.getByRole('group', { name: /Icon/ }).getByRole('radio', { name: 'Rocket' })).toBeChecked();
  await edit.getByLabel('Name', { exact: true }).fill(renamed);
  await edit.getByRole('group', { name: /Color/ }).getByRole('radio', { name: 'Purple' }).check();
  await edit.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByText('Space updated.')).toBeVisible();
  await expect(page.getByRole('heading', { level: 1, name: renamed })).toBeVisible();

  // Star it: it shows in the Library's favorites and first on Spaces.
  await page.getByRole('button', { name: `Add ${renamed} to favorites` }).click();
  await expect(page.getByRole('button', { name: `Remove ${renamed} from favorites` })).toHaveAttribute('aria-pressed', 'true');
  await page.goto('/library?tab=favorites&type=space');
  await expect(page.getByRole('link', { name: renamed })).toBeVisible();
  await page.goto('/workspaces');
  const card = page.getByRole('article').filter({ has: page.getByRole('link', { name: renamed }) });
  await expect(card).toContainText('No content yet');
  await expect(card.getByRole('button', { name: `Remove ${renamed} from favorites` })).toBeVisible();
  await card.getByRole('link', { name: renamed }).click();

  await page.getByRole('button', { name: 'Archive' }).click();
  await page.getByRole('alertdialog').getByRole('button', { name: 'Archive workspace' }).click();
  await expect(page).toHaveURL(/\/workspaces$/);
  await expect(page.getByText(renamed)).toHaveCount(0);
});
