import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { LayoutService } from '@core/layout/layout.service';
import { CurrentUrl } from './current-url.service';
import { ShellNav } from './shell-nav.service';
import { ShellAuth, memoryStorage, shellAuth } from './testing/shell-fakes';
import { SHELL_TEST_ROUTES } from './testing/shell-routes';

describe('ShellNav', () => {
  let nav: ShellNav;
  let router: Router;
  let auth: ShellAuth;
  let ai: ReturnType<typeof fakeAiStatus>;

  beforeEach(() => {
    auth = shellAuth(['ANALYST']);
    ai = fakeAiStatus();
    TestBed.configureTestingModule({
      providers: [
        provideRouter(SHELL_TEST_ROUTES),
        { provide: AuthService, useValue: auth },
        { provide: AiStatusService, useValue: ai },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
      ],
    });
    nav = TestBed.inject(ShellNav);
    router = TestBed.inject(Router);
  });

  const go = async (url: string) => {
    await router.navigateByUrl(url);
  };

  it('CurrentUrl follows completed navigations', async () => {
    const url = TestBed.inject(CurrentUrl).url;
    expect(url()).toBe('/');
    await go('/catalog/search?q=x');
    expect(url()).toBe('/catalog/search?q=x');
  });

  it('builds the rail from roles and AI status', () => {
    expect(nav.top().map((i) => i.id)).toEqual(['home', 'library', 'spaces', 'feed', 'routines', 'data', 'glossary']);
    expect(nav.bottom()).toEqual([]);
    ai.set(['ASK']);
    auth.setRoles(['PLATFORM_ADMIN']);
    expect(nav.top().map((i) => i.id)).toContain('ask');
    expect(nav.bottom().map((i) => i.id)).toEqual(['admin']);
  });

  it('tracks the active section and its item', async () => {
    await go('/dashboards');
    expect(nav.activeId()).toBe('library');
    expect(nav.activeItem()!.label).toBe('Library');
    await go('/nowhere');
    expect(nav.activeId()).toBeNull();
    expect(nav.activeItem()).toBeNull();
    expect(nav.panelAvailable()).toBeFalse();
  });

  it('offers the section panel on list pages with destinations or spaces, not on Home or editors', async () => {
    await go('/');
    expect(nav.panelAvailable()).toBeFalse();
    await go('/reports');
    expect(nav.panelAvailable()).toBeTrue();
    expect(nav.panelVisible()).toBeTrue();
    await go('/workspaces');
    expect(nav.panelAvailable()).toBeTrue();
    await go('/reports/14/edit');
    expect(nav.panelAvailable()).toBeFalse();
    expect(nav.panelVisible()).toBeFalse();
  });

  it('hides the panel when the user closed it', async () => {
    await go('/catalog');
    TestBed.inject(LayoutService).sectionPanelOpen.set(false);
    expect(nav.panelAvailable()).toBeTrue();
    expect(nav.panelVisible()).toBeFalse();
  });
});
