import { Injectable, inject } from '@angular/core';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { WhatsNewService } from './whats-new.service';

/** Actions of the Help menu (rail and mobile "More" sheet). */
@Injectable({ providedIn: 'root' })
export class HelpService {
  private readonly dialogs = inject(DialogService);
  private readonly news = inject(WhatsNewService);

  whatsNew(): void {
    void this.news.open();
  }

  async shortcuts(): Promise<void> {
    const { ShortcutsDialogComponent } = await import('./shortcuts-dialog.component');
    this.dialogs.open(ShortcutsDialogComponent, undefined, { width: '460px', ariaLabelledBy: 'shortcuts-title' });
  }
}
