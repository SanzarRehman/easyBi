import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { CatalogApi } from '@core/api/catalog-api.service';
import { HomeApi } from '@core/api/home-api.service';
import { LibraryApi } from '@core/api/library-api.service';
import { CatalogOverview, ConversationSummary, HomeView, Role, ScanJob, WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { FeedUnread } from '@core/feed/feed-unread.service';
import { AuthService } from '@core/auth/auth.service';
import { SetupApi } from '@core/api/setup-api.service';
import { SetupOverview } from '@core/api/setup-models';
import { overview as setupOverview } from '@features/setup/setup-fixtures';
import { PERSISTENT_STORAGE } from '@core/browser';
import { ApiError } from '@core/http/api-error';
import { feedItem, fakeUnread } from '@features/feed/testing/feed-fixtures';
import { libraryItem, workspace } from '@features/library/testing/library-fixtures';
import { memoryStorage, shellAuth } from '../../layout/testing/shell-fakes';
import { Observable, of, throwError } from 'rxjs';
import { HomeComponent, MAX_SUGGESTIONS, defaultSpace, greetingFor } from './home.component';

const scan = (over: Partial<ScanJob> = {}): ScanJob => ({
  id: 1,
  type: 'FULL',
  status: 'SUCCEEDED',
  triggeredBy: 'admin',
  startedAt: '2026-12-10T10:00:00Z',
  finishedAt: '2026-12-10T10:01:00Z',
  sourceVersion: null,
  schemas: 2,
  tables: 40,
  columns: 400,
  added: 3,
  changed: 2,
  removed: 1,
  unchanged: 34,
  error: null,
  ...over,
});
const overviewWith = (lastScan: ScanJob | null): CatalogOverview => ({ schemas: 2, tables: 40, views: 5, columns: 400, foreignKeys: 12, aiDescribed: 3, lastScan });

const conversation = (id: number, title: string): ConversationSummary => ({
  id,
  title,
  workspaceId: 1,
  workspaceName: 'Sales',
  questionCount: 2,
  lastQuestion: title,
  archived: false,
  favorite: false,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-02T00:00:00Z',
});

const homeView = (over: Partial<HomeView> = {}): HomeView => ({
  displayName: 'Ada Lovelace',
  greeting: 'Good morning',
  aiEnabled: true,
  suggestedQuestions: [
    { question: 'Top 10 ID by Rev', workspaceId: 2, datasetId: 7, datasetName: 'Orders' },
    { question: 'Tasks per month', workspaceId: 1, datasetId: null, datasetName: null },
    { question: 'Q3', workspaceId: 1, datasetId: 3, datasetName: 'Tasks' },
    { question: 'Q4', workspaceId: 1, datasetId: 3, datasetName: 'Tasks' },
    { question: 'Q5', workspaceId: 1, datasetId: 3, datasetName: 'Tasks' },
    { question: 'Q6', workspaceId: 1, datasetId: 3, datasetName: 'Tasks' },
  ],
  recentConversations: [conversation(5, 'Open tasks by owner')],
  favorites: [libraryItem('DASHBOARD', 7, 'Ops overview', { favorite: true })],
  recentItems: [libraryItem('REPORT', 14, 'Tasks', { lastViewedAt: '2026-12-05T00:00:00Z' }), libraryItem('DATASET', 12, 'BPA')],
  feedPreview: [feedItem({ id: 1, title: 'Open tasks above 40', read: false }), feedItem({ id: 2, title: 'Daily briefing', read: true })],
  unreadFeedCount: 1,
  spaces: [{ ...workspace(1, 'Sales', 'ADMIN', 1), color: 'PURPLE', icon: 'DASHBOARD', favorite: true, dashboardCount: 2 }, workspace(2, 'ops', null, 4)],
  ...over,
});

describe('defaultSpace', () => {
  const list = [workspace(1, 'A'), workspace(2, 'B')];
  it('keeps the space in use when the user is a member, else takes the first', () => {
    expect(defaultSpace(list, 2)).toBe(2);
    expect(defaultSpace(list, 9)).toBe(1);
    expect(defaultSpace(list, null)).toBe(1);
    expect(defaultSpace([], 1)).toBeNull();
  });
});

describe('greetingFor', () => {
  it('greets by the time of day', () => {
    expect(greetingFor(3)).toBe('Good evening');
    expect(greetingFor(5)).toBe('Good morning');
    expect(greetingFor(11)).toBe('Good morning');
    expect(greetingFor(12)).toBe('Good afternoon');
    expect(greetingFor(17)).toBe('Good afternoon');
    expect(greetingFor(18)).toBe('Good evening');
  });
});

describe('HomeComponent', () => {
  let fixture: ComponentFixture<HomeComponent>;
  let el: HTMLElement;
  let navigate: jasmine.Spy;
  let overview: jasmine.Spy;
  let setFavorite: jasmine.Spy;
  let unread: ReturnType<typeof fakeUnread>;

  interface Options {
    roles?: Role[];
    canAsk?: boolean;
    workspaces?: WorkspaceView[];
    home?: HomeView | Observable<HomeView>;
    overview?: CatalogOverview | Observable<CatalogOverview>;
    favoriteFails?: boolean;
    setup?: SetupOverview;
  }

  async function render(options: Options = {}): Promise<void> {
    const workspaces = options.workspaces ?? [workspace(1, 'Sales', 'ADMIN', 1), workspace(2, 'ops', null, 4)];
    overview = jasmine.createSpy('overview').and.returnValue(
      options.overview instanceof Observable ? options.overview : of(options.overview ?? overviewWith(scan())),
    );
    setFavorite = jasmine
      .createSpy('setFavorite')
      .and.returnValue(options.favoriteFails ? throwError(() => new ApiError(500, 'Server error')) : of(undefined));
    unread = fakeUnread(0);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: shellAuth(options.roles ?? ['ANALYST']) },
        { provide: AiStatusService, useValue: fakeAiStatus(options.canAsk === false ? [] : ['ASK']) },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
        { provide: CatalogApi, useValue: { overview } },
        { provide: WorkspaceApi, useValue: { list: () => of(workspaces) } },
        { provide: HomeApi, useValue: { get: () => (options.home instanceof Observable ? options.home : of(options.home ?? homeView())) } },
        { provide: LibraryApi, useValue: { setFavorite } },
        { provide: FeedUnread, useValue: unread },
        { provide: SetupApi, useValue: { connections: () => of(options.setup ?? setupOverview({ connections: [] })) } },
      ],
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(HomeComponent);
    el = fixture.nativeElement;
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const q = (test: string) => el.querySelector<HTMLElement>(`[data-test="${test}"]`);
  const box = () => el.querySelector<HTMLTextAreaElement>('#home-ask')!;
  const select = () => el.querySelector<HTMLSelectElement>('#home-space')!;

  function type(text: string): void {
    box().value = text;
    box().dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function press(key: string, shiftKey = false): KeyboardEvent {
    const event = new KeyboardEvent('keydown', { key, shiftKey, cancelable: true });
    box().dispatchEvent(event);
    return event;
  }

  it('greets the user by first name', async () => {
    await render();
    expect(el.querySelector('h1')!.textContent).toMatch(/^Good (morning|afternoon|evening), Ada$/);
  });

  it('passes the unread feed count to the badge', async () => {
    await render();
    expect(unread.set).toHaveBeenCalledWith(1);
  });

  describe('with AI on', () => {
    it('shows the composer in the first space and at most four suggestions, as sent', async () => {
      await render();
      expect(q('home-ask')).not.toBeNull();
      expect(q('home-ask-off')).toBeNull();
      const suggestions = Array.from(el.querySelectorAll<HTMLButtonElement>('.suggestion'));
      expect(suggestions.length).toBe(MAX_SUGGESTIONS);
      expect(suggestions.map((s) => s.textContent!.trim())).toEqual(['Top 10 ID by Rev', 'Tasks per month', 'Q3', 'Q4']);
      expect(suggestions[0].title).toBe('Uses Orders');
      expect(select().value).toBe('1');
    });

    it('hides the suggestions when there are none', async () => {
      await render({ home: homeView({ suggestedQuestions: [] }) });
      expect(q('home-suggestions')).toBeNull();
    });

    it('Enter sends the question to Ask in the chosen space; Shift+Enter does not', async () => {
      await render();
      const send = el.querySelector<HTMLButtonElement>('button[type="submit"]')!;
      expect(send.disabled).toBeTrue();
      type('  Tasks per month?  ');
      expect(send.disabled).toBeFalse();
      expect(press('Enter', true).defaultPrevented).toBeFalse();
      expect(navigate).not.toHaveBeenCalled();
      expect(press('Enter').defaultPrevented).toBeTrue();
      expect(navigate).toHaveBeenCalledWith(['/ask'], { queryParams: { q: 'Tasks per month?', send: 1, workspaceId: 1 } });
    });

    it('changing the space only changes the composer', async () => {
      await render();
      select().value = '2';
      select().dispatchEvent(new Event('change'));
      type('Orders by region');
      q('home-ask')!.dispatchEvent(new Event('submit'));
      expect(navigate).toHaveBeenCalledWith(['/ask'], { queryParams: { q: 'Orders by region', send: 1, workspaceId: 2 } });
    });

    it('"Build a dashboard" opens the AI dashboard builder with the text and the space', async () => {
      await render();
      const build = q('home-build-dashboard') as HTMLButtonElement;
      build.click();
      expect(navigate).toHaveBeenCalledWith(['/dashboards/ai'], { queryParams: { workspaceId: 1 } });
      type('  Sales overview for managers ');
      build.click();
      expect(navigate).toHaveBeenCalledWith(['/dashboards/ai'], { queryParams: { workspaceId: 1, request: 'Sales overview for managers' } });
    });

    it('a suggestion asks in its own space and dataset', async () => {
      await render();
      const buttons = el.querySelectorAll<HTMLButtonElement>('.suggestion');
      buttons[0].click();
      expect(navigate).toHaveBeenCalledWith(['/ask'], { queryParams: { q: 'Top 10 ID by Rev', send: 1, workspaceId: 2, datasetId: 7 } });
      buttons[1].click();
      expect(navigate).toHaveBeenCalledWith(['/ask'], { queryParams: { q: 'Tasks per month', send: 1, workspaceId: 1 } });
    });

    it('does not send an empty question', async () => {
      await render();
      type('   ');
      press('Enter');
      expect(navigate).not.toHaveBeenCalled();
    });

    it('without a space, explains that one is needed and does not send', async () => {
      await render({ workspaces: [] });
      expect(el.textContent).toContain('Join or create a space');
      expect(select().disabled).toBeTrue();
      type('Anything');
      press('Enter');
      expect(navigate).not.toHaveBeenCalled();
    });
  });

  describe('with AI off', () => {
    it('explains that Ask is off, with a link to the settings for AI admins', async () => {
      await render({ canAsk: false, roles: ['DATA_ADMIN'] });
      expect(q('home-ask')).toBeNull();
      expect(q('home-ask-off')!.textContent).toContain('Ask is switched off');
      expect(q('home-ask-off')!.querySelector('a')!.getAttribute('href')).toBe('/admin/ai-descriptions');
    });

    it('shows no settings link to other users', async () => {
      await render({ canAsk: false, roles: ['VIEWER'] });
      expect(q('home-ask-off')!.querySelector('a')).toBeNull();
    });

    it('also when the server says AI is off', async () => {
      await render({ home: homeView({ aiEnabled: false, recentConversations: [] }) });
      expect(q('home-ask-off')).not.toBeNull();
      expect(q('home-conversations')).toBeNull();
    });
  });

  it('lists favorites and recent items as Library cards', async () => {
    await render();
    const fav = q('home-favorites')!;
    expect(fav.querySelector('a.open')!.getAttribute('href')).toBe('/dashboards/7');
    const recent = Array.from(q('home-recent')!.querySelectorAll<HTMLAnchorElement>('a.open'));
    expect(recent.map((a) => a.getAttribute('href'))).toEqual(['/reports/14', '/datasets/12']);
    expect(q('home-recent')!.textContent).toContain('Viewed');
  });

  it('unstarring a favorite removes it from the row, and puts it back when that fails', async () => {
    await render();
    const star = () => q('home-favorites')?.querySelector<HTMLButtonElement>('eb-favorite-button button');
    star()!.click();
    fixture.detectChanges();
    expect(setFavorite).toHaveBeenCalledWith('DASHBOARD', 7, false, { silent: true });
    expect(q('home-favorites')).toBeNull();

    TestBed.resetTestingModule();
    await render({ favoriteFails: true });
    star()!.click();
    fixture.detectChanges();
    expect(q('home-favorites')).not.toBeNull();
  });

  it('shows the feed preview with unread items marked', async () => {
    await render();
    const feed = q('home-feed')!;
    expect(feed.textContent).toContain('1 new');
    const rows = Array.from(feed.querySelectorAll<HTMLAnchorElement>('a.feed-row'));
    expect(rows.length).toBe(2);
    expect(rows[0].classList).toContain('is-unread');
    expect(rows[1].classList).not.toContain('is-unread');
    expect(rows[0].getAttribute('href')).toBe('/feed');
  });

  it('lists recent conversations', async () => {
    await render();
    const link = q('home-conversations')!.querySelector<HTMLAnchorElement>('a.feed-row')!;
    expect(link.getAttribute('href')).toBe('/ask/5');
    expect(link.textContent).toContain('Open tasks by owner');
  });

  it('lists the spaces with their colour, favorite mark and counts', async () => {
    await render();
    const spaces = Array.from(el.querySelectorAll<HTMLAnchorElement>('a.space-card'));
    expect(spaces.map((a) => a.getAttribute('href'))).toEqual(['/workspaces/1', '/workspaces/2']);
    expect(spaces[0].textContent).toContain('(favorite)');
    expect(spaces[0].textContent).toContain('1 member');
    expect(spaces[0].textContent).toContain('2 dashboards');
    expect(spaces[1].textContent).toContain('4 members');
    expect(spaces[0].querySelector('eb-space-badge')).not.toBeNull();
  });

  it('shows empty states when there is nothing yet', async () => {
    await render({ home: homeView({ spaces: [], recentItems: [], favorites: [], feedPreview: [], recentConversations: [] }) });
    expect(el.textContent).toContain('No spaces yet');
    expect(el.textContent).toContain('Nothing here yet');
    expect(el.textContent).toContain('Nothing new');
    expect(el.textContent).toContain('Your questions are kept here');
    expect(q('home-favorites')).toBeNull();
  });

  it('shows an error state when Home fails to load', async () => {
    await render({ home: throwError(() => new ApiError(500, 'Server error')) });
    expect(el.querySelector('eb-error-state')).not.toBeNull();
    expect(q('home-recent')).toBeNull();
  });

  describe('setup callout', () => {
    const callout = () => el.querySelector('[data-test="setup-callout"]');

    it('invites data admins to connect data when nothing is connected', async () => {
      await render({ roles: ['DATA_ADMIN'] });
      expect(callout()!.textContent).toContain('Connect your data');
      expect(callout()!.querySelector('a')!.getAttribute('href')).toBe('/data/get');
    });

    it('leads to the next step while nothing is ready, and disappears once something is', async () => {
      await render({ roles: ['DATA_STEWARD'], setup: setupOverview() });
      expect(callout()).toBeNull(); // the fixture has a ready schema
      TestBed.resetTestingModule();
      const notReady = setupOverview();
      notReady.connections[0].schemas = notReady.connections[0].schemas.map((s) => ({ ...s, ready: false }));
      await render({ roles: ['DATA_STEWARD'], setup: notReady });
      expect(callout()!.textContent).toContain('not ready for questions yet');
      expect(callout()!.querySelector('a')!.getAttribute('href')).toMatch(/^\/setup\/4\/\d+$/);
    });

    it('is not shown to analysts', async () => {
      await render({ roles: ['ANALYST'] });
      expect(callout()).toBeNull();
    });
  });

  describe('catalog block', () => {
    const catalog = () => el.querySelector('#catalog-heading')?.closest('section') as HTMLElement | undefined;

    it('is shown to catalog readers with counts and the last scan', async () => {
      await render({ roles: ['DATA_ADMIN'] });
      expect(catalog()).toBeTruthy();
      expect(catalog()!.querySelectorAll('eb-stat-tile').length).toBe(6);
      expect(catalog()!.textContent).toContain('Full scan');
      expect(catalog()!.textContent).toContain('40 tables checked: 3 added, 2 changed');
      expect(catalog()!.querySelector('a[href="/scans"]')).not.toBeNull();
    });

    it('shows a failed scan and an unscanned catalog', async () => {
      await render({ overview: overviewWith(scan({ status: 'FAILED', type: 'INCREMENTAL', error: 'Connection refused' })) });
      expect(catalog()!.textContent).toContain('Incremental scan');
      expect(catalog()!.textContent).toContain('Connection refused');
      expect(catalog()!.querySelector('a[href="/scans"]')).toBeNull();
      TestBed.resetTestingModule();
      await render({ overview: overviewWith(null) });
      expect(catalog()!.textContent).toContain('has not been scanned yet');
    });

    it('shows an error when the overview fails', async () => {
      await render({ overview: throwError(() => new ApiError(500, 'Server error')) });
      expect(catalog()!.querySelector('eb-error-state')).not.toBeNull();
    });

    it('is hidden from users without catalog access', async () => {
      await render({ roles: ['VIEWER'] });
      expect(catalog()).toBeFalsy();
      expect(overview).not.toHaveBeenCalled();
    });
  });
});
