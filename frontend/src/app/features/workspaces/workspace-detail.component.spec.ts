import { TestBed } from '@angular/core/testing';
import { Router, provideRouter, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { LibraryApi } from '@core/api/library-api.service';
import { LibraryItem, LibraryQuery, Page, Role, WorkspaceDetail } from '@core/api/models';
import { UsersApi } from '@core/api/users-api.service';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { libraryItem, page, workspace } from '@features/library/testing/library-fixtures';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { Observable, of } from 'rxjs';
import { shellAuth } from '../../layout/testing/shell-fakes';
import { WorkspaceDetailComponent } from './workspace-detail.component';
import { WorkspaceEditDialogComponent } from './workspace-edit-dialog.component';

describe('WorkspaceDetailComponent', () => {
  let harness: RouterTestingHarness;
  let el: HTMLElement;
  let list: jasmine.Spy<(q: LibraryQuery) => Observable<Page<LibraryItem>>>;
  let get: jasmine.Spy;
  let setFavorite: jasmine.Spy;
  let dialogs: { open: jasmine.Spy; confirm: jasmine.Spy };

  const detail = (myRole: 'ADMIN' | 'VIEWER' = 'ADMIN'): WorkspaceDetail => ({
    workspace: { ...workspace(7, 'Sales', myRole, 2), description: 'Pipeline', color: 'AMBER', icon: 'ROCKET', dashboardCount: 1, reportCount: 2, datasetCount: 0 },
    members: [
      { userId: 1, username: 'ada', displayName: 'Ada Lovelace', role: myRole, addedAt: '2026-01-01T00:00:00Z' },
      { userId: 2, username: 'bob', displayName: null, role: 'VIEWER', addedAt: '2026-01-02T00:00:00Z' },
    ],
  });

  const items = [
    libraryItem('SPACE', 7, 'Sales'),
    libraryItem('REPORT', 3, 'Pipeline by stage', { workspaceId: 7 }),
    libraryItem('DASHBOARD', 4, 'Revenue', { workspaceId: 7 }),
  ];

  async function render(url = '/workspaces/7', roles: Role[] = ['ANALYST'], data = detail()): Promise<void> {
    list = jasmine.createSpy('list').and.callFake((q: LibraryQuery) => of(page(q.type ? items.filter((i) => i.type === q.type) : items)));
    get = jasmine.createSpy('get').and.returnValue(of(data));
    setFavorite = jasmine.createSpy('setFavorite').and.returnValue(of(undefined));
    dialogs = { open: jasmine.createSpy('open').and.returnValue({ closed: of(true) }), confirm: jasmine.createSpy('confirm').and.resolveTo(false) };
    TestBed.configureTestingModule({
      providers: [
        provideRouter([{ path: 'workspaces/:workspaceId', component: WorkspaceDetailComponent }], withComponentInputBinding()),
        { provide: AuthService, useValue: shellAuth(roles) },
        { provide: WorkspaceApi, useValue: { get } },
        { provide: LibraryApi, useValue: { list, setFavorite } },
        { provide: UsersApi, useValue: { list: () => of([]), directory: () => of([]) } },
        { provide: DialogService, useValue: dialogs },
      ],
    });
    harness = await RouterTestingHarness.create(url);
    el = harness.routeNativeElement!;
    await settle();
  }

  async function settle(): Promise<void> {
    for (let i = 0; i < 3; i++) {
      harness.detectChanges();
      await harness.fixture.whenStable();
    }
    harness.detectChanges();
  }

  const tab = (label: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('[role="tab"]')).find((t) => t.textContent!.trim().startsWith(label))!;
  const tabLabels = () => Array.from(el.querySelectorAll('[role="tab"]')).map((t) => t.textContent!.replace(/\s+/g, ' ').trim());
  const cardNames = () => Array.from(el.querySelectorAll('eb-library-card .name')).map((n) => n.textContent!.trim());
  const button = (text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim().includes(text));
  const lastQuery = () => list.calls.mostRecent().args[0];

  it('shows the cover, the tabs with counts and the Overview', async () => {
    await render();
    expect(get).toHaveBeenCalledWith(7);
    expect(el.querySelector('h1')!.textContent).toContain('Sales');
    expect(el.querySelector<HTMLElement>('.cover')!.style.background).toContain('linear-gradient');
    expect(el.querySelector('.cover .desc')!.textContent).toContain('Pipeline');
    expect(tabLabels()).toEqual(['Overview', 'Dashboards 1', 'Reports 2', 'Datasets 0', 'Members 2']);
    expect(tab('Overview').getAttribute('aria-selected')).toBe('true');
    expect(lastQuery()).toEqual({ tab: 'all', type: null, workspaceId: 7, size: 6, page: 0 });
    expect(el.querySelector('.stats')!.textContent).toContain('Dashboards');
    // The space itself is not listed as content; cards do not repeat the space name.
    expect(cardNames()).toEqual(['Pipeline by stage', 'Revenue']);
    expect(el.querySelector('eb-library-card .space')).toBeNull();
  });

  it('opens a content tab from the URL and lists only that type', async () => {
    await render('/workspaces/7?tab=reports');
    expect(tab('Reports').getAttribute('aria-selected')).toBe('true');
    expect(el.querySelector('[role="tabpanel"]')!.id).toBe('space-panel-reports');
    expect(lastQuery()).toEqual({ tab: 'all', type: 'REPORT', workspaceId: 7, size: 24, page: 0 });
    expect(cardNames()).toEqual(['Pipeline by stage']);
  });

  it('switches tabs through the URL and explains an empty tab', async () => {
    await render();
    tab('Datasets').click();
    await settle();
    expect(TestBed.inject(Router).url).toBe('/workspaces/7?tab=datasets');
    expect(el.textContent).toContain('No datasets here yet');
    tab('Overview').click();
    await settle();
    expect(TestBed.inject(Router).url).toBe('/workspaces/7');
  });

  it('lists members on the Members tab without reloading content', async () => {
    await render();
    const calls = list.calls.count();
    tab('Members').click();
    await settle();
    expect(list.calls.count()).toBe(calls);
    expect(el.querySelector('table caption')!.textContent).toContain('Workspace members');
    expect(el.querySelector('#ws-add-user')).not.toBeNull();
    expect(el.querySelector('#role-2')).not.toBeNull();
  });

  it('lets admins edit the space and reloads it after saving', async () => {
    await render();
    button('Edit space')!.click();
    await settle();
    expect(dialogs.open).toHaveBeenCalledWith(WorkspaceEditDialogComponent, jasmine.objectContaining({ id: 7, name: 'Sales' }), { width: '560px' });
    expect(get).toHaveBeenCalledTimes(2);
  });

  it('hides admin actions from viewers', async () => {
    await render('/workspaces/7?tab=members', ['VIEWER'], detail('VIEWER'));
    expect(button('Edit space')).toBeUndefined();
    expect(button('Archive')).toBeUndefined();
    expect(el.querySelector('#ws-add-user')).toBeNull();
    expect(el.querySelector('.meta')!.textContent).toContain('Viewer');
  });

  it('stars the space', async () => {
    await render();
    const star = el.querySelector<HTMLButtonElement>('.cover eb-favorite-button button')!;
    expect(star.getAttribute('aria-pressed')).toBe('false');
    star.click();
    await settle();
    expect(setFavorite).toHaveBeenCalledWith('SPACE', 7, true, { silent: true });
    expect(star.getAttribute('aria-pressed')).toBe('true');
  });
});
