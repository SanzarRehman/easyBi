import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { CreateKind, CreateService } from './create.service';
import { HelpService } from './help/help.service';
import { RailComponent } from './rail.component';
import { ShellAuth, memoryStorage, shellAuth, shellDataFakes } from './testing/shell-fakes';
import { SHELL_TEST_ROUTES } from './testing/shell-routes';

describe('RailComponent', () => {
  let fixture: ComponentFixture<RailComponent>;
  let el: HTMLElement;
  let auth: ShellAuth;
  let create: { kinds: jasmine.Spy; create: jasmine.Spy };
  let help: jasmine.SpyObj<HelpService>;

  function render(roles: Role[] = ['ANALYST'], kinds: CreateKind[] = ['report', 'dashboard', 'dataset'], unread = 0): void {
    auth = shellAuth(roles);
    create = { kinds: jasmine.createSpy('kinds').and.returnValue(kinds), create: jasmine.createSpy('create').and.resolveTo() };
    help = jasmine.createSpyObj<HelpService>('HelpService', ['whatsNew', 'shortcuts']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter(SHELL_TEST_ROUTES),
        ...shellDataFakes(unread),
        { provide: AuthService, useValue: auth },
        { provide: AiStatusService, useValue: fakeAiStatus(['ASK']) },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
        { provide: CreateService, useValue: create },
        { provide: HelpService, useValue: help },
      ],
    });
    fixture = TestBed.createComponent(RailComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const railIds = () => Array.from(el.querySelectorAll('[data-rail]')).map((a) => a.getAttribute('data-rail'));
  const item = (id: string) => el.querySelector<HTMLElement>(`[data-rail="${id}"]`)!;
  const menuItems = () => Array.from(document.querySelectorAll<HTMLButtonElement>('.cdk-overlay-container [role="menuitem"]'));

  async function navigate(url: string): Promise<void> {
    await TestBed.inject(Router).navigateByUrl(url);
    fixture.detectChanges();
  }

  it('renders the top items, Create, Help and the account menu; no Admin for analysts', () => {
    render();
    expect(railIds()).toEqual(['home', 'ask', 'library', 'spaces', 'feed', 'routines', 'data', 'glossary', 'create', 'help']);
    expect(el.querySelector('eb-user-menu')).not.toBeNull();
    expect(item('library').textContent).toContain('Library');
    expect(item('feed').classList).not.toContain('is-soon');
    expect(el.querySelector('#rail-tip-feed')!.textContent).not.toContain('Coming soon');
    expect(el.querySelector('#rail-tip-library')!.textContent).toBe('Dashboards, reports and datasets');
  });

  it('adds Admin at the bottom for admins, linking to their first admin page', () => {
    render(['PLATFORM_ADMIN']);
    expect(railIds()).toContain('admin');
    expect(item('admin').getAttribute('href')).toBe('/admin/users');
    expect(el.querySelector('.bottom [data-rail="admin"]')).not.toBeNull();
  });

  it('marks the current section with aria-current', async () => {
    render(['PLATFORM_ADMIN']);
    await navigate('/');
    expect(item('home').getAttribute('aria-current')).toBe('page');
    await navigate('/reports/3');
    expect(item('home').getAttribute('aria-current')).toBeNull();
    expect(item('library').getAttribute('aria-current')).toBe('page');
    expect(item('library').classList).toContain('is-active');
    await navigate('/admin/access');
    expect(item('admin').getAttribute('aria-current')).toBe('page');
  });

  it('moves focus with the arrow keys, Home and End', () => {
    render();
    const items = Array.from(el.querySelectorAll<HTMLElement>('.rail-item, .avatar-btn'));
    const press = (key: string) => {
      const event = new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true });
      (document.activeElement as HTMLElement).dispatchEvent(event);
      return event;
    };
    items[0].focus();
    expect(press('ArrowDown').defaultPrevented).toBeTrue();
    expect(document.activeElement).toBe(items[1]);
    press('ArrowUp');
    press('ArrowUp');
    expect(document.activeElement).toBe(items[items.length - 1]);
    press('Home');
    expect(document.activeElement).toBe(items[0]);
    press('End');
    expect(document.activeElement).toBe(items[items.length - 1]);
    expect(press('a').defaultPrevented).toBeFalse();
  });

  it('ignores arrow keys when focus is outside the rail items', () => {
    render();
    const event = new KeyboardEvent('keydown', { key: 'ArrowDown', cancelable: true });
    fixture.componentInstance.onKey(event);
    expect(event.defaultPrevented).toBeFalse();
  });

  it('Create opens a menu with what the user may create', () => {
    render(['PLATFORM_ADMIN'], ['report', 'dashboard', 'dataset', 'space']);
    item('create').click();
    fixture.detectChanges();
    expect(menuItems().map((b) => b.textContent!.trim())).toEqual(['Report', 'Dashboard', 'Dataset', 'Space']);
    menuItems()[2].click();
    expect(create.create).toHaveBeenCalledWith('dataset');
  });

  it('Help opens What\'s new and the keyboard shortcuts', () => {
    render();
    item('help').click();
    fixture.detectChanges();
    expect(menuItems().map((b) => b.textContent!.trim())).toEqual(["What's new", 'Keyboard shortcuts']);
    menuItems()[0].click();
    expect(help.whatsNew).toHaveBeenCalled();
    item('help').click();
    fixture.detectChanges();
    menuItems()[1].click();
    expect(help.shortcuts).toHaveBeenCalled();
  });
  it('shows the unread feed count on Feed, capped at 99+', () => {
    render(['ANALYST'], undefined, 3);
    expect(el.querySelector('[data-test="rail-badge-feed"]')!.textContent!.trim()).toBe('3');
    expect(el.querySelector('[data-rail="feed"]')!.textContent).toContain('3 unread');
    TestBed.resetTestingModule();
    render(['ANALYST'], undefined, 120);
    expect(el.querySelector('[data-test="rail-badge-feed"]')!.textContent!.trim()).toBe('99+');
    TestBed.resetTestingModule();
    render();
    expect(el.querySelector('[data-test="rail-badge-feed"]')).toBeNull();
  });
});
