import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { aiErrorMessage } from '@core/ai/ai-errors';
import { AiStatusService } from '@core/ai/ai-status.service';
import { AiDescriptionsApi } from '@core/api/ai-descriptions-api.service';
import { DescriptionView, ReviewRequest, ReviewStatus } from '@core/api/models';
import { errorMessage } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { COLUMN_ROLES, ColumnExtras, columnReview, formatCodes, hasCodes, pendingCount, reviewAll, TABLE_KINDS, TableExtras, tableReview } from './review-state';

const STATUS_LABEL: Record<string, string> = { NONE: 'None', SUGGESTED: 'Awaiting review', APPROVED: 'Approved', REJECTED: 'Rejected' };

/**
 * Review of one table's AI descriptions: the database comment for reference, the AI suggestion (editable) with the
 * table's kind and grain and each column's role, unit and code meanings, approve or reject for the table and for
 * each column, or everything pending at once. "Generate" asks the AI for a new
 * suggestion (only when the AI assistant is on). Used in the review queue and on the catalog table page.
 */
@Component({
  selector: 'eb-description-review',
  imports: [IconComponent, ErrorStateComponent, SkeletonComponent, SpinnerComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './description-review.component.html',
  styleUrl: './description-review.component.scss',
})
export class DescriptionReviewComponent {
  private readonly api = inject(AiDescriptionsApi);
  protected readonly ai = inject(AiStatusService);

  readonly tableId = input.required<number>();
  /** Show the table name as a heading (the catalog page already has one). */
  readonly showTitle = input(true);
  readonly reviewed = output<DescriptionView>();

  protected readonly source = rxResource({ request: () => this.tableId(), loader: ({ request }) => this.api.table(request) });
  protected readonly view = signal<DescriptionView | null>(null);
  protected readonly tableText = signal('');
  protected readonly columnTexts = signal<Record<string, string>>({});
  protected readonly tableExtras = signal<TableExtras>({});
  protected readonly columnExtras = signal<Partial<Record<string, ColumnExtras>>>({});
  protected readonly kinds = TABLE_KINDS;
  protected readonly roles = COLUMN_ROLES;
  protected readonly hasCodes = hasCodes;
  protected readonly busy = signal<string | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly message = signal('');
  protected readonly pending = computed(() => {
    const v = this.view();
    return v ? pendingCount(v) : 0;
  });
  protected readonly statusLabel = (s: string) => STATUS_LABEL[s] ?? s;

  constructor() {
    effect(() => {
      const v = this.source.value();
      untracked(() => v && this.show(v));
    });
  }

  private show(v: DescriptionView): void {
    this.view.set(v);
    this.tableText.set(v.aiDescription ?? '');
    this.columnTexts.set(Object.fromEntries(v.columns.map((c) => [c.name, c.aiDescription ?? ''])));
    this.tableExtras.set({ kind: v.kind ?? '', grain: v.grain ?? '' });
    this.columnExtras.set(Object.fromEntries(v.columns.map((c) => [c.name, { role: c.role ?? '', unit: c.unit ?? '', codes: formatCodes(c.values) }])));
  }

  setColumnText(name: string, text: string): void {
    this.columnTexts.update((m) => ({ ...m, [name]: text }));
  }

  setTableExtra(key: keyof TableExtras, value: string): void {
    this.tableExtras.update((e) => ({ ...e, [key]: value }));
  }

  setColumnExtra(name: string, key: keyof ColumnExtras, value: string): void {
    this.columnExtras.update((m) => ({ ...m, [name]: { ...m[name], [key]: value } }));
  }

  protected kindHint(kind: string | undefined): string {
    return this.kinds.find((k) => k.value === kind)?.hint ?? '';
  }

  generate(): void {
    this.busy.set('generate');
    this.error.set(null);
    this.api.generate(this.tableId()).subscribe({
      next: (v) => {
        this.busy.set(null);
        this.show(v);
        this.message.set('New AI suggestion ready for review.');
      },
      error: (e: unknown) => {
        this.busy.set(null);
        this.error.set(aiErrorMessage(e).message);
      },
    });
  }

  reviewTable(status: ReviewStatus): void {
    const v = this.view();
    if (v) this.send('table', tableReview(v, status, this.tableText(), this.tableExtras()), status === 'APPROVED' ? 'Table description approved.' : 'Table description rejected.');
  }

  reviewColumn(name: string, status: ReviewStatus): void {
    const v = this.view();
    if (v) this.send(`col:${name}`, columnReview(v, name, status, this.columnTexts()[name], this.columnExtras()[name]), `${name}: ${status === 'APPROVED' ? 'approved' : 'rejected'}.`);
  }

  reviewEverything(status: ReviewStatus): void {
    const v = this.view();
    const request = v ? reviewAll(v, status, this.tableText(), this.columnTexts(), this.columnExtras(), this.tableExtras()) : null;
    if (request) this.send('all', request, status === 'APPROVED' ? 'All suggestions approved.' : 'All suggestions rejected.');
  }

  private send(key: string, request: ReviewRequest, done: string): void {
    this.busy.set(key);
    this.error.set(null);
    this.api.review(this.tableId(), request, { silent: true }).subscribe({
      next: (v) => {
        this.busy.set(null);
        this.show(v);
        this.message.set(done);
        this.reviewed.emit(v);
      },
      error: (e: unknown) => {
        this.busy.set(null);
        this.error.set(errorMessage(e));
      },
    });
  }
}
