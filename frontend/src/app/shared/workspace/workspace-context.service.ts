import { Injectable, inject, signal } from '@angular/core';
import { PERSISTENT_STORAGE } from '@core/browser';

const KEY = 'easybi.workspace';

/** The workspace the user last worked in (remembered across sessions); null = all workspaces. */
@Injectable({ providedIn: 'root' })
export class WorkspaceContext {
  private readonly storage = inject(PERSISTENT_STORAGE);
  readonly current = signal<number | null>(this.initial());

  set(id: number | null): void {
    this.current.set(id);
    if (id === null) this.storage.removeItem(KEY);
    else this.storage.setItem(KEY, String(id));
  }

  private initial(): number | null {
    const n = Number(this.storage.getItem(KEY));
    return Number.isInteger(n) && n > 0 ? n : null;
  }
}
