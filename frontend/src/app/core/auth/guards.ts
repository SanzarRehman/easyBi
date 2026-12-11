import { inject } from '@angular/core';
import { CanActivateChildFn, CanActivateFn, CanMatchFn, Router } from '@angular/router';
import { Role } from '../api/models';
import { AuthService } from './auth.service';

/** Signed-in users only; others go to the login page and come back afterwards. */
export const authGuard: CanActivateFn & CanActivateChildFn = (_route, state) => {
  const auth = inject(AuthService);
  const router = inject(Router);
  if (auth.isAuthenticated()) {
    const pending = auth.consumeReturnUrl();
    if (pending && pending !== state.url && state.url === '/') {
      return router.parseUrl(pending);
    }
    return true;
  }
  return router.createUrlTree(['/login'], {
    queryParams: state.url && state.url !== '/' ? { returnUrl: state.url } : {},
  });
};

/** The login page is for signed-out users only. */
export const guestGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  return auth.isAuthenticated() ? inject(Router).createUrlTree(['/']) : true;
};

/**
 * Users holding at least one of `roles`; others are sent to the "no access" page. Keep the lists in
 * core/auth/roles.ts so routes, navigation and buttons agree.
 */
export function roleGuard(roles: readonly Role[]): CanActivateFn & CanMatchFn {
  return () => {
    const auth = inject(AuthService);
    if (auth.hasAnyRole(roles)) {
      return true;
    }
    return inject(Router).createUrlTree(['/denied']);
  };
}
