import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { AuthConfig } from '@core/api/models';
import { AuthService, AuthStatus } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { LoginComponent } from './login.component';

describe('LoginComponent', () => {
  let fixture: ComponentFixture<LoginComponent>;
  let auth: {
    status: ReturnType<typeof signal<AuthStatus>>;
    config: ReturnType<typeof signal<AuthConfig | null>>;
    isAuthenticated: jasmine.Spy;
    startOidcLogin: jasmine.Spy;
    loginLocal: jasmine.Spy;
    bootstrap: jasmine.Spy;
  };
  let router: { navigateByUrl: jasmine.Spy };

  function create(config: AuthConfig | null, inputs: Record<string, string> = {}, status: AuthStatus = 'ready') {
    auth = {
      status: signal(status),
      config: signal(config),
      isAuthenticated: jasmine.createSpy('isAuthenticated').and.returnValue(false),
      startOidcLogin: jasmine.createSpy('startOidcLogin'),
      loginLocal: jasmine.createSpy('loginLocal').and.resolveTo({}),
      bootstrap: jasmine.createSpy('bootstrap').and.resolveTo(),
    };
    router = { navigateByUrl: jasmine.createSpy('navigateByUrl').and.resolveTo(true) };
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: auth },
        { provide: Router, useValue: router },
      ],
    });
    fixture = TestBed.createComponent(LoginComponent);
    for (const [key, value] of Object.entries(inputs)) {
      fixture.componentRef.setInput(key, value);
    }
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  const oidc: AuthConfig = { mode: 'OIDC', loginUrl: '/oauth2/authorization/keycloak' };
  const local: AuthConfig = { mode: 'LOCAL', loginUrl: null };

  it('OIDC: one button that starts single sign-on with the return address', () => {
    const el = create(oidc, { returnUrl: '/catalog/tables/3' });
    expect(el.querySelector('form')).toBeNull();
    (el.querySelector('button') as HTMLButtonElement).click();
    expect(auth.startOidcLogin).toHaveBeenCalledWith('/catalog/tables/3');
  });

  it('OIDC: an unsafe return address is dropped', () => {
    const el = create(oidc, { returnUrl: '//evil.example.com' });
    (el.querySelector('button') as HTMLButtonElement).click();
    expect(auth.startOidcLogin).toHaveBeenCalledWith(null);
  });

  it('shows the error sent back by the server', () => {
    const el = create(oidc, { error: 'Your account is disabled in EasyBI' });
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Your account is disabled in EasyBI');
  });

  it('tells the user when the session expired', () => {
    const el = create(oidc, { reason: 'expired' });
    expect(el.textContent).toContain('Your session has ended');
  });

  it('LOCAL: validates, signs in and goes to the return address', async () => {
    const el = create(local, { returnUrl: '/scans' });
    const form = el.querySelector('form')!;
    form.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    expect(auth.loginLocal).not.toHaveBeenCalled();
    expect(el.textContent).toContain('Enter your username.');

    fixture.componentInstance['form'].setValue({ username: ' admin ', password: 'pw' });
    form.dispatchEvent(new Event('submit'));
    await fixture.whenStable();
    expect(auth.loginLocal).toHaveBeenCalledWith('admin', 'pw');
    expect(router.navigateByUrl).toHaveBeenCalledWith('/scans');
  });

  it('LOCAL: shows the server message and clears the password on failure', async () => {
    const el = create(local);
    auth.loginLocal.and.rejectWith(new ApiError(401, 'Wrong username or password'));
    fixture.componentInstance['form'].setValue({ username: 'admin', password: 'bad' });
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    await fixture.whenStable();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Wrong username or password');
    expect(fixture.componentInstance['form'].controls.password.value).toBe('');
    expect(router.navigateByUrl).not.toHaveBeenCalled();
  });

  it('server unavailable: offers a retry', async () => {
    const el = create(null, {}, 'unavailable');
    expect(el.textContent).toContain('Cannot reach the EasyBI server');
    (el.querySelector('button') as HTMLButtonElement).click();
    await fixture.whenStable();
    expect(auth.bootstrap).toHaveBeenCalled();
  });

  it('shows the brand hero with decorative floating cards hidden from assistive technology', () => {
    const el = create(oidc);
    expect(el.querySelector('h2#hero-title')!.textContent).toContain('From question to dashboard');
    expect(el.querySelector('.hero')!.getAttribute('aria-labelledby')).toBe('hero-title');
    const cards = Array.from(el.querySelectorAll('.float'));
    expect(cards.length).toBeGreaterThan(0);
    expect(cards.every((card) => card.closest('[aria-hidden="true"]') !== null)).toBeTrue();
  });

  it('OIDC: the button reads "Continue with single sign-on"', () => {
    const el = create(oidc);
    expect(el.querySelector('button')!.textContent).toContain('Continue with single sign-on');
  });

  it('OIDC: shows a message when single sign-on is not configured', () => {
    const el = create(oidc);
    auth.startOidcLogin.and.throwError(new Error('Single sign-on is not configured'));
    (el.querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Single sign-on is not configured');
  });
});
