import { InjectionToken } from '@angular/core';

/** Full-page navigation and session storage, behind tokens so tests can replace them. */
export interface BrowserLocation {
  assign(url: string): void;
}

export const BROWSER_LOCATION = new InjectionToken<BrowserLocation>('BROWSER_LOCATION', {
  providedIn: 'root',
  factory: () => ({ assign: (url: string) => window.location.assign(url) }),
});

export const BROWSER_STORAGE = new InjectionToken<Storage>('BROWSER_STORAGE', {
  providedIn: 'root',
  factory: () => window.sessionStorage,
});

export const PERSISTENT_STORAGE = new InjectionToken<Storage>('PERSISTENT_STORAGE', {
  providedIn: 'root',
  factory: () => window.localStorage,
});
