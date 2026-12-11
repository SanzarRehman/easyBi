import { HttpClient, HttpContext } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { AuthConfig, LogoutResult, Me, Role } from '../api/models';
import { ALLOW_ANONYMOUS, ApiError, SILENT_ERRORS } from '../http/api-error';
import { BROWSER_LOCATION, BROWSER_STORAGE } from '../browser';
import { hasAnyRole } from './roles';

const RETURN_URL_KEY = 'easybi.returnUrl';

export type AuthStatus = 'loading' | 'ready' | 'unavailable';

/**
 * The signed-in user and how to sign in and out. `bootstrap()` runs once before the first route is resolved
 * (app initializer): it fetches the CSRF cookie, the sign-in mode and the current user.
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly location = inject(BROWSER_LOCATION);
  private readonly storage = inject(BROWSER_STORAGE);

  private readonly userState = signal<Me | null>(null);
  private readonly configState = signal<AuthConfig | null>(null);
  private readonly statusState = signal<AuthStatus>('loading');

  readonly user = this.userState.asReadonly();
  readonly config = this.configState.asReadonly();
  readonly status = this.statusState.asReadonly();
  readonly isAuthenticated = computed(() => this.userState() !== null);
  readonly roles = computed<readonly Role[]>(() => this.userState()?.roles ?? []);
  readonly isOidc = computed(() => this.configState()?.mode === 'OIDC');

  private readonly quiet = () => new HttpContext().set(SILENT_ERRORS, true).set(ALLOW_ANONYMOUS, true);

  async bootstrap(): Promise<void> {
    this.statusState.set('loading');
    try {
      await this.refreshCsrf();
      const [config, user] = await Promise.all([this.loadConfig(), this.loadMe()]);
      this.configState.set(config);
      this.userState.set(user);
      this.statusState.set('ready');
    } catch {
      // Server down or misconfigured: the login screen explains it and offers a retry.
      this.statusState.set('unavailable');
    }
  }

  hasAnyRole(roles: readonly Role[]): boolean {
    return hasAnyRole(this.roles(), roles);
  }

  /** GET /api/auth/csrf sets the XSRF-TOKEN cookie that Angular echoes in X-XSRF-TOKEN on writes. */
  async refreshCsrf(): Promise<void> {
    await firstValueFrom(this.http.get('/api/auth/csrf', { context: this.quiet() }));
  }

  async loginLocal(username: string, password: string): Promise<Me> {
    const me = await firstValueFrom(
      this.http.post<Me>('/api/auth/login', { username, password }, { context: this.quiet() }),
    );
    this.userState.set(me);
    // The session id changed on sign-in; take a fresh token for it.
    await this.refreshCsrf().catch(() => undefined);
    return me;
  }

  /** OIDC: full-page navigation to the provider; the backend brings the browser back to "/". */
  startOidcLogin(returnUrl?: string | null): void {
    const loginUrl = this.configState()?.loginUrl;
    if (!loginUrl) {
      throw new Error('Single sign-on is not configured');
    }
    this.rememberReturnUrl(returnUrl);
    this.location.assign(loginUrl);
  }

  async logout(): Promise<void> {
    let result: LogoutResult | null = null;
    try {
      result = await firstValueFrom(this.http.post<LogoutResult>('/api/auth/logout', {}, { context: this.quiet() }));
    } catch {
      // Even if the call fails the local session state is dropped.
    }
    this.userState.set(null);
    this.storage.removeItem(RETURN_URL_KEY);
    if (result?.redirectUrl) {
      this.location.assign(result.redirectUrl); // ends the Keycloak session too
      return;
    }
    await this.refreshCsrf().catch(() => undefined);
    await this.router.navigate(['/login']);
  }

  /** Called by the HTTP interceptor on any 401: the session is gone. */
  sessionExpired(currentUrl: string): void {
    if (!this.userState() && this.router.url.startsWith('/login')) {
      return;
    }
    this.userState.set(null);
    const returnUrl = currentUrl && !currentUrl.startsWith('/login') ? currentUrl : null;
    void this.router.navigate(['/login'], {
      queryParams: { returnUrl, reason: 'expired' },
    });
  }

  rememberReturnUrl(url?: string | null): void {
    if (url && url.startsWith('/') && !url.startsWith('//') && !url.startsWith('/login')) {
      this.storage.setItem(RETURN_URL_KEY, url);
    } else {
      this.storage.removeItem(RETURN_URL_KEY);
    }
  }

  /** The page the user wanted before an OIDC round trip, once. Only same-app paths are accepted. */
  consumeReturnUrl(): string | null {
    const url = this.storage.getItem(RETURN_URL_KEY);
    this.storage.removeItem(RETURN_URL_KEY);
    return url && url.startsWith('/') && !url.startsWith('//') ? url : null;
  }

  private loadConfig(): Promise<AuthConfig> {
    return firstValueFrom(this.http.get<AuthConfig>('/api/auth/config', { context: this.quiet() }));
  }

  private async loadMe(): Promise<Me | null> {
    try {
      return await firstValueFrom(this.http.get<Me>('/api/auth/me', { context: this.quiet() }));
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) {
        return null;
      }
      throw error;
    }
  }
}
