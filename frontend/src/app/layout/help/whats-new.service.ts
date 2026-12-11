import { Injectable, inject } from '@angular/core';
import { PERSISTENT_STORAGE } from '@core/browser';
import { DialogService } from '@shared/components/dialog/dialog.service';

/** Bump when there is something new to announce; each user sees each release's dialog once per browser. */
export const WHATS_NEW_RELEASE = 'wave4';
export const WHATS_NEW_KEY = 'easybi.whatsNew';

/** The one-time "What's new" dialog (also reachable from Help). */
@Injectable({ providedIn: 'root' })
export class WhatsNewService {
  private readonly storage = inject(PERSISTENT_STORAGE);
  private readonly dialogs = inject(DialogService);
  private opening = false;

  get seen(): boolean {
    return this.storage.getItem(WHATS_NEW_KEY) === WHATS_NEW_RELEASE;
  }

  /** Opens the dialog unless this release was already shown; it counts as seen once it is on screen. */
  async showOnce(): Promise<void> {
    if (this.seen || this.opening) return;
    if (await this.open()) this.storage.setItem(WHATS_NEW_KEY, WHATS_NEW_RELEASE);
  }

  /** Opens the dialog; false when its code could not be loaded (e.g. offline), so it is offered again later. */
  async open(): Promise<boolean> {
    this.opening = true;
    try {
      const { WhatsNewDialogComponent } = await import('./whats-new-dialog.component');
      this.dialogs.open(WhatsNewDialogComponent, undefined, { width: '720px', ariaLabelledBy: 'whats-new-title', autoFocus: '[data-autofocus]' });
      return true;
    } catch {
      return false;
    } finally {
      this.opening = false;
    }
  }
}
