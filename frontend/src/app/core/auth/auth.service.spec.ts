import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { BROWSER_LOCATION, BROWSER_STORAGE } from '../browser';
import { apiErrorInterceptor } from '../http/api-error.interceptor';
import { AuthService } from './auth.service';

class MemoryStorage implements Pick<Storage, 'getItem' | 'setItem' | 'removeItem'> {
  private data = new Map<string, string>();
  getItem(key: string): string | null {
    return this.data.get(key) ?? null;
  }
  setItem(key: string, value: string): void {
    this.data.set(key, value);
  }
  removeItem(key: string): void {
    this.data.delete(key);
  }
}

describe('AuthService', () => {
  let service: AuthService;
  let backend: HttpTestingController;
  let location: { assign: jasmine.Spy };
  let router: { navigate: jasmine.Spy; url: string };
  let storage: MemoryStorage;
  const me = { id: 3, username: 'north.analyst', displayName: 'Nora North', roles: ['ANALYST'] };

  beforeEach(() => {
    location = { assign: jasmine.createSpy('assign') };
    router = { navigate: jasmine.createSpy('navigate').and.resolveTo(true), url: '/catalog' };
    storage = new MemoryStorage();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        { provide: BROWSER_LOCATION, useValue: location },
        { provide: BROWSER_STORAGE, useValue: storage },
        { provide: Router, useValue: router },
      ],
    });
    service = TestBed.inject(AuthService);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  async function bootstrapWith(user: object | null, config = { mode: 'OIDC', loginUrl: '/oauth2/authorization/keycloak' }) {
    const done = service.bootstrap();
    backend.expectOne('/api/auth/csrf').flush({ headerName: 'X-XSRF-TOKEN' });
    await Promise.resolve();
    await new Promise((r) => setTimeout(r));
    backend.expectOne('/api/auth/config').flush(config);
    const meRequest = backend.expectOne('/api/auth/me');
    if (user) meRequest.flush(user);
    else meRequest.flush(null, { status: 401, statusText: 'Unauthorized' });
    await done;
  }

  it('bootstrap loads the CSRF cookie, sign-in mode and the current user', async () => {
    await bootstrapWith(me);
    expect(service.status()).toBe('ready');
    expect(service.isAuthenticated()).toBeTrue();
    expect(service.isOidc()).toBeTrue();
    expect(service.roles()).toEqual(['ANALYST']);
    expect(service.hasAnyRole(['ANALYST', 'VIEWER'])).toBeTrue();
    expect(service.hasAnyRole(['PLATFORM_ADMIN'])).toBeFalse();
  });

  it('bootstrap treats 401 from /me as signed out, not as a lost session', async () => {
    await bootstrapWith(null);
    expect(service.status()).toBe('ready');
    expect(service.isAuthenticated()).toBeFalse();
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('bootstrap reports the server as unavailable when it cannot be reached', async () => {
    const done = service.bootstrap();
    backend.expectOne('/api/auth/csrf').error(new ProgressEvent('error'), { status: 0 });
    await done;
    expect(service.status()).toBe('unavailable');
  });

  it('bootstrap reports unavailable when /me fails with a server error', async () => {
    const done = service.bootstrap();
    backend.expectOne('/api/auth/csrf').flush({});
    await new Promise((r) => setTimeout(r));
    backend.expectOne('/api/auth/config').flush({ mode: 'LOCAL', loginUrl: null });
    backend.expectOne('/api/auth/me').flush({ detail: 'boom' }, { status: 500, statusText: 'Error' });
    await done;
    expect(service.status()).toBe('unavailable');
  });

  it('startOidcLogin remembers where to return and navigates to the provider', async () => {
    await bootstrapWith(null);
    service.startOidcLogin('/catalog/tables/9');
    expect(storage.getItem('easybi.returnUrl')).toBe('/catalog/tables/9');
    expect(location.assign).toHaveBeenCalledWith('/oauth2/authorization/keycloak');
  });

  it('startOidcLogin fails clearly when single sign-on is not configured', async () => {
    await bootstrapWith(null, { mode: 'LOCAL', loginUrl: null as unknown as string });
    expect(() => service.startOidcLogin()).toThrowError(/not configured/);
  });

  it('only same-app paths are remembered and returned', () => {
    service.rememberReturnUrl('//evil.example.com');
    expect(service.consumeReturnUrl()).toBeNull();
    service.rememberReturnUrl('/login?x=1');
    expect(service.consumeReturnUrl()).toBeNull();
    service.rememberReturnUrl('/scans');
    expect(service.consumeReturnUrl()).toBe('/scans');
    expect(service.consumeReturnUrl()).toBeNull(); // consumed once
  });

  it('loginLocal signs in and refreshes the CSRF token', async () => {
    const result = service.loginLocal('admin', 'secret');
    const login = backend.expectOne('/api/auth/login');
    expect(login.request.body).toEqual({ username: 'admin', password: 'secret' });
    login.flush(me);
    await new Promise((r) => setTimeout(r));
    backend.expectOne('/api/auth/csrf').flush({});
    expect(await result).toEqual(me as never);
    expect(service.user()?.username).toBe('north.analyst');
  });

  it('loginLocal rejects with the server message', async () => {
    const result = service.loginLocal('admin', 'wrong');
    backend.expectOne('/api/auth/login').flush({ detail: 'Wrong username or password' }, { status: 401, statusText: 'x' });
    await expectAsync(result).toBeRejectedWithError('Wrong username or password');
    expect(service.isAuthenticated()).toBeFalse();
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('logout follows the provider sign-out URL when there is one', async () => {
    await bootstrapWith(me);
    const done = service.logout();
    backend.expectOne('/api/auth/logout').flush({ redirectUrl: 'http://kc/logout?x=1' });
    await done;
    expect(service.isAuthenticated()).toBeFalse();
    expect(location.assign).toHaveBeenCalledWith('http://kc/logout?x=1');
  });

  it('logout without a provider goes to the login page', async () => {
    await bootstrapWith(me);
    const done = service.logout();
    backend.expectOne('/api/auth/logout').flush({ redirectUrl: null });
    await new Promise((r) => setTimeout(r));
    backend.expectOne('/api/auth/csrf').flush({});
    await done;
    expect(location.assign).not.toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['/login']);
  });

  it('logout still signs out locally when the call fails', async () => {
    await bootstrapWith(me);
    const done = service.logout();
    backend.expectOne('/api/auth/logout').flush(null, { status: 500, statusText: 'x' });
    await new Promise((r) => setTimeout(r));
    backend.expectOne('/api/auth/csrf').flush({});
    await done;
    expect(service.isAuthenticated()).toBeFalse();
    expect(router.navigate).toHaveBeenCalledWith(['/login']);
  });

  it('sessionExpired drops the user and goes to login with the return address', async () => {
    await bootstrapWith(me);
    service.sessionExpired('/catalog/tables/4');
    expect(service.isAuthenticated()).toBeFalse();
    expect(router.navigate).toHaveBeenCalledWith(['/login'], {
      queryParams: { returnUrl: '/catalog/tables/4', reason: 'expired' },
    });
  });

  it('sessionExpired does nothing more when already on the login page and signed out', () => {
    router.url = '/login';
    service.sessionExpired('/login');
    expect(router.navigate).not.toHaveBeenCalled();
  });
});
