import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { Role } from '../api/models';
import { AuthService } from './auth.service';
import { authGuard, guestGuard, roleGuard } from './guards';
import { hasAnyRole } from './roles';

describe('guards', () => {
  let signedIn: boolean;
  let roles: Role[];
  let pending: string | null;
  let router: Router;

  beforeEach(() => {
    signedIn = false;
    roles = [];
    pending = null;
    const auth = {
      isAuthenticated: () => signedIn,
      hasAnyRole: (required: readonly Role[]) => hasAnyRole(roles, required),
      consumeReturnUrl: () => {
        const url = pending;
        pending = null;
        return url;
      },
    };
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: AuthService, useValue: auth }] });
    router = TestBed.inject(Router);
  });

  const state = (url: string) => ({ url }) as RouterStateSnapshot;
  const route = {} as ActivatedRouteSnapshot;
  const run = <T>(fn: () => T) => TestBed.runInInjectionContext(fn);
  const serialize = (result: unknown) => router.serializeUrl(result as UrlTree);

  describe('authGuard', () => {
    it('sends signed-out users to the login page with the requested address', () => {
      const result = run(() => authGuard(route, state('/catalog/tables/3')));
      expect(serialize(result)).toBe('/login?returnUrl=%2Fcatalog%2Ftables%2F3');
    });

    it('does not add a return address for the home page', () => {
      expect(serialize(run(() => authGuard(route, state('/'))))).toBe('/login');
    });

    it('lets signed-in users through', () => {
      signedIn = true;
      expect(run(() => authGuard(route, state('/catalog')))).toBeTrue();
    });

    it('after a single sign-on round trip, continues to the page that was asked for', () => {
      signedIn = true;
      pending = '/scans';
      expect(serialize(run(() => authGuard(route, state('/'))))).toBe('/scans');
      expect(run(() => authGuard(route, state('/')))).toBeTrue();
    });
  });

  describe('guestGuard', () => {
    it('lets signed-out users see the login page', () => {
      expect(run(() => guestGuard(route, state('/login')))).toBeTrue();
    });

    it('sends signed-in users home', () => {
      signedIn = true;
      expect(serialize(run(() => guestGuard(route, state('/login'))))).toBe('/');
    });
  });

  describe('roleGuard', () => {
    it('allows users holding one of the roles', () => {
      roles = ['DATA_ADMIN'];
      expect(run(() => roleGuard(['PLATFORM_ADMIN', 'DATA_ADMIN'])(route, state('/admin/access')))).toBeTrue();
    });

    it('sends everyone else to the no-access page', () => {
      roles = ['ANALYST'];
      expect(serialize(run(() => roleGuard(['PLATFORM_ADMIN'])(route, state('/admin/users'))))).toBe('/denied');
    });
  });
});
