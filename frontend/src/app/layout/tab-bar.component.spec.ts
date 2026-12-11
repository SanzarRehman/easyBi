import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { MoreSheetComponent } from './more-sheet.component';
import { TabBarComponent } from './tab-bar.component';
import { memoryStorage, shellAuth, shellDataFakes } from './testing/shell-fakes';
import { SHELL_TEST_ROUTES } from './testing/shell-routes';

describe('TabBarComponent', () => {
  let fixture: ComponentFixture<TabBarComponent>;
  let el: HTMLElement;
  let dialogs: { open: jasmine.Spy };

  function render(roles: Role[] = ['ANALYST'], canAsk = true, unread = 0): void {
    dialogs = { open: jasmine.createSpy('open') };
    TestBed.configureTestingModule({
      providers: [
        provideRouter(SHELL_TEST_ROUTES),
        ...shellDataFakes(unread),
        { provide: AuthService, useValue: shellAuth(roles) },
        { provide: AiStatusService, useValue: fakeAiStatus(canAsk ? ['ASK'] : []) },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
        { provide: DialogService, useValue: dialogs },
      ],
    });
    fixture = TestBed.createComponent(TabBarComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const tabs = () => Array.from(el.querySelectorAll('[data-tab]')).map((t) => t.getAttribute('data-tab'));
  const more = () => el.querySelector<HTMLButtonElement>('[data-tab="more"]')!;

  async function at(url: string): Promise<void> {
    await TestBed.inject(Router).navigateByUrl(url);
    fixture.detectChanges();
  }

  it('shows four primary tabs, then More', () => {
    render();
    expect(tabs()).toEqual(['home', 'ask', 'library', 'spaces', 'more']);
  });

  it('tops up with the next items that are not coming soon', () => {
    render(['ANALYST'], false);
    // Feed has shipped (FEATURES.feed is on), so it fills the fourth tab.
    expect(tabs()).toEqual(['home', 'library', 'spaces', 'feed', 'more']);
  });

  it('marks the current tab, or More for a section outside the tabs', async () => {
    render();
    await at('/dashboards');
    expect(el.querySelector('[data-tab="library"]')!.getAttribute('aria-current')).toBe('page');
    expect(more().classList).not.toContain('is-active');
    await at('/catalog');
    expect(el.querySelector('[aria-current="page"]')).toBeNull();
    expect(more().classList).toContain('is-active');
    await at('/nowhere');
    expect(more().classList).not.toContain('is-active');
  });

  it('More opens the sheet with the rest of the rail', async () => {
    render();
    await fixture.componentInstance.openMore();
    expect(dialogs.open).toHaveBeenCalledWith(
      MoreSheetComponent,
      { exclude: ['home', 'ask', 'library', 'spaces'] },
      jasmine.objectContaining({ ariaLabelledBy: 'more-title', width: '100%' }),
    );
  });

  it('the More button opens the sheet', async () => {
    render();
    more().click();
    await fixture.whenStable();
    await new Promise((r) => setTimeout(r));
    expect(dialogs.open).toHaveBeenCalled();
  });
  it('shows the unread feed count on the Feed tab', () => {
    render(['ANALYST'], false, 4);
    expect(el.querySelector('[data-test="tab-badge-feed"]')!.textContent!.trim()).toBe('4');
    expect(el.querySelector('[data-tab="feed"]')!.textContent).toContain('4 unread');
  });
});
