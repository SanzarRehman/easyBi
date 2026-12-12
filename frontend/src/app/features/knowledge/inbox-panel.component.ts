import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { InboxItem, InboxType, KnowledgeDecision } from '@core/api/knowledge-models';
import { ToastService } from '@core/notify/toast.service';
import { DescriptionReviewComponent } from '@features/ai/descriptions/description-review.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { CountPipe } from '@shared/pipes/format.pipes';

export const INBOX_PAGE_SIZE = 25;

const key = (i: { type: InboxType; id: number }) => `${i.type}:${i.id}`;

/**
 * What awaits review, most-used first: drafted descriptions (open one to edit it in place) or suggested joins.
 * Admins tick items and approve or reject them together; each item is decided on its own.
 */
@Component({
  selector: 'eb-inbox-panel',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, DescriptionReviewComponent, CountPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './inbox-panel.component.html',
  styleUrl: './inbox-panel.component.scss',
})
export class InboxPanelComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly toast = inject(ToastService);

  readonly schemaId = input<number | null>(null);
  readonly canDecide = input(false);
  readonly changed = output<void>();

  protected readonly type = signal<InboxType>('DESCRIPTION');
  protected readonly page = signal(0);
  protected readonly selected = signal<ReadonlySet<string>>(new Set());
  protected readonly open = signal<number | null>(null);
  protected readonly deciding = signal<KnowledgeDecision | null>(null);

  protected readonly inbox = rxResource({
    request: () => ({ schemaId: this.schemaId(), type: this.type(), page: this.page() }),
    loader: ({ request }) => this.api.inbox({ ...request, size: INBOX_PAGE_SIZE }),
  });

  protected readonly items = computed(() => this.inbox.value()?.items ?? []);
  protected readonly total = computed(() => this.inbox.value()?.total ?? 0);
  protected readonly pages = computed(() => Math.max(1, Math.ceil(this.total() / INBOX_PAGE_SIZE)));
  protected readonly allSelected = computed(() => this.items().length > 0 && this.items().every((i) => this.selected().has(key(i))));

  constructor() {
    // A new schema or type starts on the first page with nothing ticked.
    effect(() => {
      this.schemaId();
      this.type();
      untracked(() => {
        this.page.set(0);
        this.selected.set(new Set());
        this.open.set(null);
      });
    });
  }

  protected isSelected(item: InboxItem): boolean {
    return this.selected().has(key(item));
  }

  protected setType(type: InboxType): void {
    this.type.set(type);
  }

  protected toggle(item: InboxItem): void {
    const next = new Set(this.selected());
    if (!next.delete(key(item))) next.add(key(item));
    this.selected.set(next);
  }

  protected toggleAll(): void {
    this.selected.set(this.allSelected() ? new Set() : new Set(this.items().map(key)));
  }

  protected toggleOpen(item: InboxItem): void {
    this.open.set(this.open() === item.id ? null : item.id);
  }

  protected go(page: number): void {
    this.page.set(Math.min(Math.max(0, page), this.pages() - 1));
    this.selected.set(new Set());
  }

  protected decide(decision: KnowledgeDecision): void {
    const refs = this.items().filter((i) => this.isSelected(i)).map((i) => ({ type: i.type, id: i.id }));
    if (refs.length === 0) return;
    this.deciding.set(decision);
    this.api.decide(refs, decision).subscribe({
      next: (result) => {
        this.deciding.set(null);
        const verb = decision === 'APPROVE' ? 'Approved' : 'Rejected';
        if (result.done) this.toast.success(`${verb} ${result.done} ${result.done === 1 ? 'item' : 'items'}.`);
        if (result.failed.length) this.toast.warning(result.failed.map((f) => f.error).slice(0, 3).join(' '), `${result.failed.length} not decided`);
        this.afterChange();
      },
      error: () => this.deciding.set(null),
    });
  }

  /** The inline review saved: refresh the list and the readiness. */
  protected reviewed(): void {
    this.open.set(null);
    this.afterChange();
  }

  protected confidence(item: InboxItem): string | null {
    return item.confidence === null ? null : `${Math.round(item.confidence * 100)}% confidence`;
  }

  private afterChange(): void {
    this.selected.set(new Set());
    this.inbox.reload();
    this.changed.emit();
  }
}
