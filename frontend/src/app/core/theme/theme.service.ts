import { DOCUMENT } from '@angular/common';
import { Injectable, effect, inject, signal } from '@angular/core';
import { PERSISTENT_STORAGE } from '../browser';

export type Theme = 'light' | 'dark';
const KEY = 'easybi.theme';

/** Light / dark theme: sets data-theme on <html>; the tokens in styles/_tokens.scss do the rest. */
@Injectable({ providedIn: 'root' })
export class ThemeService {
  private readonly document = inject(DOCUMENT);
  private readonly storage = inject(PERSISTENT_STORAGE);
  readonly theme = signal<Theme>(this.initial());

  constructor() {
    effect(() => {
      const theme = this.theme();
      this.document.documentElement.setAttribute('data-theme', theme);
      this.storage.setItem(KEY, theme);
    });
  }

  toggle(): void {
    this.theme.update((t) => (t === 'light' ? 'dark' : 'light'));
  }

  private initial(): Theme {
    const stored = this.storage.getItem(KEY);
    return stored === 'dark' || stored === 'light' ? stored : 'light';
  }
}
