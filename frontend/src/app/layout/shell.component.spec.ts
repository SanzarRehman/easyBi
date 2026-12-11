import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { CatalogApi } from '@core/api/catalog-api.service';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { ReportApi } from '@core/api/report-api.service';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { LayoutService } from '@core/layout/layout.service';
import { of } from 'rxjs';
import { WhatsNewService } from './help/whats-new.service';
import { ShellComponent } from './shell.component';
import { memoryStorage, shellAuth, shellDataFakes } from './testing/shell-fakes';
import { SHELL_TEST_ROUTES } from './testing/shell-routes';

describe('ShellComponent', () => {
  let fixture: ComponentFixture<ShellComponent>;
  let el: HTMLElement;
  let whatsNew: jasmine.SpyObj<WhatsNewService>;

  beforeEach(async () => {
    whatsNew = jasmine.createSpyObj<WhatsNewService>('WhatsNewService', ['showOnce', 'open']);
    whatsNew.showOnce.and.resolveTo();
    TestBed.configureTestingModule({
      providers: [
        provideRouter(SHELL_TEST_ROUTES),
        ...shellDataFakes(),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: shellAuth(['ANALYST']) },
        { provide: AiStatusService, useValue: fakeAiStatus(['ASK']) },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
        { provide: CatalogApi, useValue: { search: () => of({ query: '', tables: [], columns: [] }) } },
        { provide: DashboardApi, useValue: { list: () => of([]) } },
        { provide: ReportApi, useValue: { list: () => of([]) } },
        { provide: WorkspaceApi, useValue: { list: () => of([]) } },
        { provide: WhatsNewService, useValue: whatsNew },
      ],
    });
    fixture = TestBed.createComponent(ShellComponent);
    el = fixture.nativeElement;
    fixture.detectChanges();
    await fixture.whenStable();
  });

  async function at(url: string): Promise<void> {
    await TestBed.inject(Router).navigateByUrl(url);
    fixture.detectChanges();
  }

  it('renders the rail, the top bar, the tab bar and the main area', () => {
    expect(el.querySelector('eb-rail')).not.toBeNull();
    expect(el.querySelector('eb-topbar')).not.toBeNull();
    expect(el.querySelector('eb-tab-bar')).not.toBeNull();
    expect(el.querySelector('main#eb-main')).not.toBeNull();
  });

  it("shows What's new once after the first render", () => {
    expect(whatsNew.showOnce).toHaveBeenCalledTimes(1);
  });

  it('shows the section panel only where it is available and open', async () => {
    await at('/');
    expect(el.querySelector('eb-section-panel')).toBeNull();
    await at('/catalog');
    expect(el.querySelector('eb-section-panel')).not.toBeNull();
    TestBed.inject(LayoutService).sectionPanelOpen.set(false);
    fixture.detectChanges();
    expect(el.querySelector('eb-section-panel')).toBeNull();
  });

  it('the skip link moves focus to the content', () => {
    const skip = el.querySelector<HTMLAnchorElement>('a.skip')!;
    const event = new MouseEvent('click', { cancelable: true, bubbles: true });
    skip.dispatchEvent(event);
    expect(event.defaultPrevented).toBeTrue();
    expect(document.activeElement).toBe(el.querySelector('#eb-main'));
  });
});
