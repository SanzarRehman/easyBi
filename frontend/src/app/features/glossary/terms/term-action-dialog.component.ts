import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { TermSummary, TermView } from '@core/api/glossary-models';
import { errorMessage } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Observable, Subject, catchError, debounceTime, map, of, startWith, switchMap } from 'rxjs';
import { actionLabel } from '../glossary-meta';

export type WorkflowAction = 'submit' | 'approve' | 'reject' | 'deprecate' | 'restore';

export interface TermActionData {
  term: TermView;
  action: WorkflowAction;
}

const HELP: Record<WorkflowAction, string> = {
  submit: 'Stewards review it next. It is not used as an approved term until someone approves it.',
  approve: 'The term becomes the approved, live definition.',
  reject: 'It goes back to draft. Tell the author what to change.',
  deprecate: 'The term stays readable but is marked as no longer in use. Point readers to the term that replaces it.',
  restore: 'The term becomes approved again and its replacement is cleared.',
};

/**
 * Confirms one workflow step with an optional comment (required to reject). Deprecate can name a replacement,
 * chosen among APPROVED terms. Closes with the updated term; server messages (409, 403) show inline.
 */
@Component({
  selector: 'eb-term-action-dialog',
  imports: [IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); confirm()" aria-labelledby="term-action-title" novalidate>
    <div class="eb-dialog__header"><h2 id="term-action-title">{{ title }}: {{ data.term.name }}</h2></div>
    <div class="eb-dialog__body eb-stack">
      <p class="eb-muted">{{ help }}</p>
      @if (data.action === 'deprecate') {
        <div class="eb-field">
          <label for="replacement-search">Replaced by <span class="eb-subtle">(optional, approved terms only)</span></label>
          @if (replacement(); as r) {
            <div class="picked" data-test="replacement">
              <eb-icon name="book" [size]="14" /> <span>{{ r.name }}</span>
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="replacement.set(null)" [attr.aria-label]="'Clear replacement ' + r.name"><eb-icon name="x" [size]="14" /></button>
            </div>
          } @else {
            <input id="replacement-search" class="eb-input" type="search" autocomplete="off" placeholder="Search approved terms…" (input)="search$.next($any($event.target).value)" />
            <ul class="options" role="listbox" aria-label="Approved terms">
              @for (t of candidates(); track t.id) {
                <li role="option" aria-selected="false" tabindex="0" (click)="replacement.set(t)" (keydown.enter)="replacement.set(t)">
                  {{ t.name }} <span class="eb-subtle">{{ t.domain?.name ?? '' }}</span>
                </li>
              } @empty {
                <li class="eb-subtle none" role="presentation">No approved term matches.</li>
              }
            </ul>
          }
        </div>
      }
      <div class="eb-field">
        <label for="action-comment">Comment <span class="eb-subtle">{{ data.action === 'reject' ? '(required)' : '(optional)' }}</span></label>
        <textarea id="action-comment" class="eb-textarea" rows="3" maxlength="1000" [attr.aria-required]="data.action === 'reject'" [value]="comment()" (input)="comment.set($any($event.target).value)"></textarea>
      </div>
      @if (error(); as message) {
        <div class="eb-banner eb-banner--danger" role="alert">
          <eb-icon name="alert" />
          <div class="eb-banner__body">{{ message }}</div>
        </div>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn" [class.eb-btn--primary]="!danger" [class.eb-btn--danger]="danger" [disabled]="saving()" data-test="confirm-action">
        @if (saving()) {
          <eb-spinner [size]="12" />
        }
        {{ title }}
      </button>
    </div>
  </form>`,
  styles: `
    .picked {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
    }
    .options {
      max-height: 180px;
      margin: var(--eb-space-1) 0 0;
      padding: var(--eb-space-1);
      overflow: auto;
      list-style: none;
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius);
    }
    li[role='option'] {
      display: flex;
      justify-content: space-between;
      gap: var(--eb-space-2);
      padding: var(--eb-space-1) var(--eb-space-2);
      border-radius: var(--eb-radius-sm);
      cursor: pointer;
      &:hover,
      &:focus-visible {
        background: var(--eb-surface-2);
      }
    }
    .none {
      padding: var(--eb-space-1) var(--eb-space-2);
    }
  `,
})
export class TermActionDialogComponent {
  protected readonly ref = inject<DialogRef<TermView>>(DialogRef);
  protected readonly data = inject<TermActionData>(DIALOG_DATA);
  private readonly api = inject(GlossaryApi);

  private readonly revision = this.data.term.pendingRevision?.status ?? null;
  protected readonly title = actionLabel(this.data.action, this.data.action === 'deprecate' || this.data.action === 'restore' ? null : this.revision).replace('…', '');
  protected readonly help = HELP[this.data.action];
  protected readonly danger = this.data.action === 'reject' || this.data.action === 'deprecate';

  protected readonly comment = signal('');
  protected readonly replacement = signal<TermSummary | null>(null);
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly search$ = new Subject<string>();
  private readonly found = signal<TermSummary[]>([]);
  protected readonly candidates = computed(() => this.found().filter((t) => t.id !== this.data.term.id));

  constructor() {
    if (this.data.action === 'deprecate') {
      this.search$
        .pipe(
          debounceTime(250),
          startWith(''),
          switchMap((q) =>
            this.api.terms({ status: 'APPROVED', q, size: 20 }).pipe(
              map((p) => p.items),
              catchError(() => of<TermSummary[]>([])),
            ),
          ),
          takeUntilDestroyed(inject(DestroyRef)),
        )
        .subscribe((items) => this.found.set(items));
    }
  }

  confirm(): void {
    const comment = this.comment().trim();
    if (this.data.action === 'reject' && !comment) {
      this.error.set('Say why it is rejected, so the author knows what to change.');
      return;
    }
    this.saving.set(true);
    this.error.set(null);
    this.call(comment || null).subscribe({
      next: (term) => this.ref.close(term),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }

  private call(comment: string | null): Observable<TermView> {
    const id = this.data.term.id;
    const silent = { silent: true };
    switch (this.data.action) {
      case 'submit':
        return this.api.submit(id, comment, silent);
      case 'approve':
        return this.api.approve(id, comment, silent);
      case 'reject':
        return this.api.reject(id, comment ?? '', silent);
      case 'deprecate':
        return this.api.deprecate(id, this.replacement()?.id ?? null, comment, silent);
      case 'restore':
        return this.api.restore(id, comment, silent);
    }
  }
}
