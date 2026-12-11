import { Injectable, inject, signal } from '@angular/core';
import { ConversationApi } from '@core/api/conversation-api.service';
import { ConversationSummary } from '@core/api/models';

/** The user's recent conversations, shared by the Ask section panel and the conversation page. */
@Injectable({ providedIn: 'root' })
export class ConversationList {
  private readonly api = inject(ConversationApi);
  readonly items = signal<ConversationSummary[]>([]);
  readonly loading = signal(false);
  readonly failed = signal(false);

  reload(): void {
    this.loading.set(true);
    this.api.list({ size: 30 }).subscribe({
      next: (page) => {
        this.items.set(page.items);
        this.failed.set(false);
        this.loading.set(false);
      },
      error: () => {
        this.failed.set(true);
        this.loading.set(false);
      },
    });
  }
}
