import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { AuthService } from '@core/auth/auth.service';
import { ThemeService } from '@core/theme/theme.service';
import { ShellAuth, shellAuth } from './testing/shell-fakes';
import { UserMenuComponent } from './user-menu.component';

describe('UserMenuComponent', () => {
  let fixture: ComponentFixture<UserMenuComponent>;
  let el: HTMLElement;
  let auth: ShellAuth;
  let theme: { theme: ReturnType<typeof signal<'light' | 'dark'>>; toggle: jasmine.Spy };

  function render(displayName: string | null = 'Ada Lovelace', variant: 'rail' | 'bar' = 'bar'): void {
    auth = shellAuth(['DATA_ADMIN', 'ANALYST'], displayName);
    theme = { theme: signal<'light' | 'dark'>('light'), toggle: jasmine.createSpy('toggle') };
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: auth },
        { provide: ThemeService, useValue: theme },
      ],
    });
    fixture = TestBed.createComponent(UserMenuComponent);
    fixture.componentRef.setInput('variant', variant);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const avatar = () => el.querySelector<HTMLButtonElement>('.avatar-btn')!;
  const menu = () => document.querySelector<HTMLElement>('.cdk-overlay-container .account')!;
  const open = () => {
    avatar().click();
    fixture.detectChanges();
  };
  const item = (text: string) => Array.from(menu().querySelectorAll<HTMLButtonElement>('[role="menuitem"]')).find((b) => b.textContent!.includes(text))!;

  it('shows the initials and names the account', () => {
    render();
    expect(avatar().textContent!.trim()).toBe('AL');
    expect(avatar().getAttribute('aria-label')).toBe('Account menu for Ada Lovelace');
    expect(avatar().classList).not.toContain('is-rail');
  });

  it('falls back to the username', () => {
    render(null, 'rail');
    expect(avatar().textContent!.trim()).toBe('A');
    expect(avatar().classList).toContain('is-rail');
  });

  it('lists the user and roles and toggles the theme', () => {
    render();
    open();
    expect(menu().querySelector('.name')!.textContent).toBe('Ada Lovelace');
    expect(menu().textContent).toContain('ada');
    expect(Array.from(menu().querySelectorAll('.roles .eb-badge')).map((b) => b.textContent)).toEqual(['Data admin', 'Analyst']);
    const toggle = menu().querySelector<HTMLButtonElement>('[data-test="theme-toggle"]')!;
    expect(toggle.textContent).toContain('Dark theme');
    toggle.click();
    expect(theme.toggle).toHaveBeenCalled();
  });

  it('offers the light theme in dark mode', () => {
    render();
    theme.theme.set('dark');
    open();
    expect(menu().querySelector('[data-test="theme-toggle"]')!.textContent).toContain('Light theme');
  });

  it('signs out', async () => {
    render();
    open();
    item('Sign out').click();
    await fixture.whenStable();
    expect(auth.logout).toHaveBeenCalled();
  });

  it('re-enables sign out when it fails', async () => {
    render();
    auth.logout.and.rejectWith(new Error('down'));
    await expectAsync(fixture.componentInstance.signOut()).toBeRejected();
    expect(fixture.componentInstance['signingOut']()).toBeFalse();
  });
});
