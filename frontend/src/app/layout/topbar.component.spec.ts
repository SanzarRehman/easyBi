import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { CatalogApi } from '@core/api/catalog-api.service';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { LayoutService } from '@core/layout/layout.service';
import { of } from 'rxjs';
import { TopbarComponent } from './topbar.component';
import { memoryStorage, shellAuth, shellDataFakes } from './testing/shell-fakes';
import { SHELL_TEST_ROUTES } from './testing/shell-routes';

describe('TopbarComponent', () => {
  let fixture: ComponentFixture<TopbarComponent>;
  let el: HTMLElement;

  function render(roles: Role[] = ['ANALYST'], canAsk = true, unread = 0): void {
    TestBed.configureTestingModule({
      providers: [
        provideRouter(SHELL_TEST_ROUTES),
        ...shellDataFakes(unread),
        { provide: AuthService, useValue: shellAuth(roles) },
        { provide: AiStatusService, useValue: fakeAiStatus(canAsk ? ['ASK'] : []) },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
        { provide: CatalogApi, useValue: { search: () => of({ query: '', tables: [], columns: [] }) } },
      ],
    });
    fixture = TestBed.createComponent(TopbarComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const q = (test: string) => el.querySelector<HTMLElement>(`[data-test="${test}"]`);

  async function at(url: string): Promise<void> {
    await TestBed.inject(Router).navigateByUrl(url);
    fixture.detectChanges();
  }

  it('shows Ask AI only when the user can ask', () => {
    render();
    expect(q('topbar-ask')!.getAttribute('href')).toBe('/ask');
    TestBed.resetTestingModule();
    render(['ANALYST'], false);
    expect(q('topbar-ask')).toBeNull();
  });

  it('shows the notifications bell while the feed is coming', () => {
    render();
    expect(q('topbar-bell')!.getAttribute('href')).toBe('/feed');
  });

  it('shows catalog search to catalog readers only', () => {
    render(['ANALYST']);
    expect(el.querySelector('eb-global-search')).not.toBeNull();
    TestBed.resetTestingModule();
    render(['VIEWER']);
    expect(el.querySelector('eb-global-search')).toBeNull();
  });

  it('offers to show the section panel only when it is available but closed', async () => {
    render();
    await at('/catalog');
    expect(q('show-section-panel')).toBeNull();
    const layout = TestBed.inject(LayoutService);
    layout.sectionPanelOpen.set(false);
    fixture.detectChanges();
    expect(q('show-section-panel')!.getAttribute('aria-label')).toBe('Show the Data panel');
    q('show-section-panel')!.click();
    fixture.detectChanges();
    expect(layout.sectionPanelOpen()).toBeTrue();
    expect(q('show-section-panel')).toBeNull();
    layout.sectionPanelOpen.set(false);
    await at('/');
    expect(q('show-section-panel')).toBeNull();
  });

  it('renders breadcrumbs, the last one as the current page', () => {
    render();
    TestBed.inject(BreadcrumbService).set([
      { label: 'Catalog', url: '/catalog' },
      { label: 'orders', url: null },
    ]);
    fixture.detectChanges();
    const crumbs = el.querySelectorAll('.crumbs li');
    expect(crumbs.length).toBe(2);
    expect(crumbs[0].querySelector('a')!.getAttribute('href')).toBe('/catalog');
    expect(crumbs[1].querySelector('[aria-current="page"]')!.textContent).toBe('orders');
  });
  it('the bell shows the unread count', () => {
    render(['ANALYST'], true, 2);
    const bell = el.querySelector('[data-test="topbar-bell"]')!;
    expect(bell.getAttribute('aria-label')).toBe('Feed, 2 unread');
    expect(bell.querySelector('[data-test="topbar-badge"]')!.textContent!.trim()).toBe('2');
    TestBed.resetTestingModule();
    render();
    expect(el.querySelector('[data-test="topbar-bell"]')!.getAttribute('aria-label')).toBe('Feed');
    expect(el.querySelector('[data-test="topbar-badge"]')).toBeNull();
  });
});
