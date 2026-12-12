import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { DocumentExcerpt, DocumentFact, FactKind, FactStatus, KnowledgeDocument } from '@core/api/knowledge-models';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe } from '@shared/pipes/format.pipes';
import { Subscription, switchMap, takeWhile, timer } from 'rxjs';
import {
  CHANGE_ACTIONS,
  FACT_KINDS,
  FACT_LABELS,
  appliedLink,
  documentKindLabel,
  factFields,
  factRows,
  factTitle,
  fromForm,
  highlight,
  readLabel,
  readPercent,
  toForm,
} from './document-facts';

export const DOCUMENT_POLL_MS = 3000;
const PAGE_SIZE = 50;

/**
 * One document: read it with the AI (administrators), then review its facts. Each fact shows the sentence it came
 * from (and the surrounding text on request), what approving would do, and any problem that would stop it; a
 * steward approves it as is, edits it first, or rejects it. For change requests, "What it touches" lists the
 * tables it names and the datasets, reports, dashboards and terms that depend on them.
 */
@Component({
  selector: 'eb-document-review',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, AgoPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './document-review.component.html',
  styleUrl: './document-review.component.scss',
})
export class DocumentReviewComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly toast = inject(ToastService);
  private readonly destroyRef = inject(DestroyRef);

  readonly documentId = input.required<number>();
  readonly canRead = input(false);
  readonly back = output<void>();

  protected readonly document = rxResource({ request: () => this.documentId(), loader: ({ request }) => this.api.document(request) });
  protected readonly status = signal<FactStatus | null>('PENDING');
  protected readonly kind = signal<FactKind | null>(null);
  protected readonly page = signal(0);
  private readonly version = signal(0);
  protected readonly facts = rxResource({
    request: () => ({ id: this.documentId(), status: this.status(), kind: this.kind(), page: this.page(), v: this.version() }),
    loader: ({ request }) => this.api.facts(request.id, { status: request.status, kind: request.kind, page: request.page, size: PAGE_SIZE }),
  });
  protected readonly showImpact = signal(false);
  protected readonly impact = rxResource({
    request: () => (this.showImpact() ? { id: this.documentId(), v: this.version() } : undefined),
    loader: ({ request }) => this.api.documentImpact(request!.id),
  });

  protected readonly running = computed(() => this.document.value()?.readStatus === 'RUNNING');
  protected readonly applicable = computed(() => (this.facts.value()?.items ?? []).filter((f) => f.status === 'PENDING' && !f.problem));
  protected readonly pages = computed(() => {
    const p = this.facts.value();
    return p ? Math.max(1, Math.ceil(p.total / p.size)) : 1;
  });

  protected readonly statuses: { value: FactStatus | null; label: string }[] = [
    { value: 'PENDING', label: 'To review' },
    { value: 'APPROVED', label: 'Approved' },
    { value: 'REJECTED', label: 'Rejected' },
    { value: null, label: 'All' },
  ];
  protected readonly kinds = FACT_KINDS;
  protected readonly labels = FACT_LABELS;
  protected readonly actions = CHANGE_ACTIONS;
  protected readonly kindLabel = documentKindLabel;
  protected readonly readLabel = readLabel;
  protected readonly percent = readPercent;
  protected readonly title = factTitle;
  protected readonly rows = factRows;
  protected readonly fields = factFields;
  protected readonly link = appliedLink;
  protected readonly highlight = highlight;

  // ---- per-fact state
  protected readonly busy = signal<number | 'all' | 'read' | null>(null);
  protected readonly errors = signal<Record<number, string>>({});
  protected readonly editing = signal<number | null>(null);
  protected readonly form = signal<Record<string, string>>({});
  protected readonly note = signal('');
  protected readonly excerpts = signal<Record<number, DocumentExcerpt | 'loading' | 'failed'>>({});

  private poll: Subscription | null = null;

  constructor() {
    // A document that is being read (now or when it was opened) is followed until reading ends.
    effect(() => {
      const doc = this.document.value();
      untracked(() => {
        if (doc?.readStatus === 'RUNNING' && !this.poll) this.follow(doc.id);
      });
    });
    this.destroyRef.onDestroy(() => this.poll?.unsubscribe());
  }

  protected setStatus(value: FactStatus | null): void {
    this.status.set(value);
    this.page.set(0);
  }

  protected setKind(value: string): void {
    this.kind.set((value || null) as FactKind | null);
    this.page.set(0);
  }

  protected read(): void {
    this.busy.set('read');
    this.api.readDocument(this.documentId()).subscribe({
      next: (doc) => {
        this.busy.set(null);
        this.document.set(doc);
        this.follow(doc.id);
      },
      error: () => this.busy.set(null),
    });
  }

  protected approve(f: DocumentFact): void {
    this.decide(f, 'APPROVE');
  }

  protected reject(f: DocumentFact): void {
    this.decide(f, 'REJECT');
  }

  protected edit(f: DocumentFact): void {
    this.editing.set(f.id);
    this.form.set(toForm(f.kind, f.payload));
    this.note.set('');
  }

  protected setField(key: string, value: string): void {
    this.form.update((form) => ({ ...form, [key]: value }));
  }

  protected cancelEdit(): void {
    this.editing.set(null);
  }

  protected saveEdit(f: DocumentFact): void {
    this.decide(f, 'APPROVE', fromForm(f.kind, this.form()), this.note());
  }

  protected approveAll(): void {
    const ids = this.applicable().map((f) => f.id);
    if (!ids.length) return;
    this.busy.set('all');
    this.api.decideFacts(this.documentId(), ids, 'APPROVE').subscribe({
      next: (result) => {
        this.busy.set(null);
        const failed = result.failed.length ? `; ${result.failed.length} could not be applied` : '';
        this.toast.success(`${result.done} ${result.done === 1 ? 'fact' : 'facts'} approved${failed}.`);
        this.errors.set(Object.fromEntries(result.failed.map((x) => [x.id, x.error])));
        this.refresh();
      },
      error: () => this.busy.set(null),
    });
  }

  protected toggleContext(f: DocumentFact): void {
    const current = this.excerpts()[f.id];
    if (current && current !== 'failed') {
      this.excerpts.update(({ [f.id]: _, ...rest }) => rest);
      return;
    }
    this.excerpts.update((map) => ({ ...map, [f.id]: 'loading' }));
    this.api.excerpt(f.documentId, f.chunk).subscribe({
      next: (e) => this.excerpts.update((map) => ({ ...map, [f.id]: e })),
      error: () => this.excerpts.update((map) => ({ ...map, [f.id]: 'failed' })),
    });
  }

  protected excerptOf(f: DocumentFact): DocumentExcerpt | null {
    const e = this.excerpts()[f.id];
    return e && e !== 'loading' && e !== 'failed' ? e : null;
  }

  protected prevPage(): void {
    this.page.update((p) => Math.max(0, p - 1));
  }

  protected nextPage(): void {
    this.page.update((p) => Math.min(this.pages() - 1, p + 1));
  }

  private decide(f: DocumentFact, decision: 'APPROVE' | 'REJECT', payload?: Record<string, unknown>, note?: string): void {
    this.busy.set(f.id);
    this.api.decideFact(f.id, decision, payload ?? null, note?.trim() || null).subscribe({
      next: () => {
        this.busy.set(null);
        this.editing.set(null);
        this.errors.update(({ [f.id]: _, ...rest }) => rest);
        this.toast.success(decision === 'APPROVE' ? `Approved: ${factTitle(f)}` : `Rejected: ${factTitle(f)}`);
        this.refresh();
      },
      error: (e: unknown) => {
        this.busy.set(null);
        this.errors.update((map) => ({ ...map, [f.id]: errorMessage(e) }));
      },
    });
  }

  private refresh(): void {
    this.version.update((v) => v + 1);
    this.document.reload();
  }

  private follow(id: number): void {
    this.poll?.unsubscribe();
    this.poll = timer(DOCUMENT_POLL_MS, DOCUMENT_POLL_MS)
      .pipe(
        switchMap(() => this.api.document(id)),
        takeWhile((d: KnowledgeDocument) => d.readStatus === 'RUNNING', true),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe({
        next: (d) => {
          this.document.set(d);
          if (d.readStatus !== 'RUNNING') {
            this.poll = null;
            this.version.update((v) => v + 1);
          }
        },
        error: () => (this.poll = null),
      });
  }
}
