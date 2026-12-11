import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { DomainView, TermView } from '@core/api/glossary-models';
import { errorMessage } from '@core/http/api-error';
import { UserPickerComponent } from '@shared/catalog/user-picker.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Observable, catchError, concat, last, of } from 'rxjs';
import { domainTree, flattenTree } from '../glossary-meta';
import { aiDraftMessage, isStaleVersion, parseSynonyms } from './term-form';

export interface TermDialogData {
  domains: DomainView[];
  /** The term to edit; absent when creating. */
  term?: TermView;
  /** Pre-selected domain of a new term. */
  domainId?: number | null;
}

/**
 * Create or edit a term. Editing an APPROVED term saves a pending revision (the form starts from that revision when
 * there is one). Sends `expectedVersion`, so a stale edit answers 409 with a clear "reload" message. "Draft with AI"
 * (existing terms only) fills the definition and suggests synonyms; nothing is saved until Save.
 */
@Component({
  selector: 'eb-term-dialog',
  imports: [IconComponent, SpinnerComponent, UserPickerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './term-dialog.component.html',
  styles: `
    .ai-row {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      flex-wrap: wrap;
    }
    .suggest {
      display: flex;
      flex-wrap: wrap;
      gap: var(--eb-space-1);
    }
    .suggest button[aria-pressed='true'] {
      background: var(--eb-accent-subtle-2);
      color: var(--eb-accent-text);
    }
  `,
})
export class TermDialogComponent {
  protected readonly ref = inject<DialogRef<TermView>>(DialogRef);
  protected readonly data = inject<TermDialogData>(DIALOG_DATA);
  private readonly api = inject(GlossaryApi);

  private readonly start = this.data.term?.pendingRevision ?? this.data.term;
  protected readonly editing = !!this.data.term;
  /** Saving an APPROVED term creates (or updates) a pending revision. */
  protected readonly revision = this.data.term?.status === 'APPROVED';

  protected readonly name = signal(this.start?.name ?? '');
  protected readonly key = signal('');
  protected readonly definition = signal(this.start?.definition ?? '');
  protected readonly domainId = signal<number | null>(this.start ? (this.start.domain?.id ?? null) : (this.data.domainId ?? null));
  protected readonly ownerId = signal<number | null>(this.start?.owner?.id ?? null);
  protected readonly certified = signal(
    this.data.term?.pendingRevision?.certified ?? this.data.term?.certificationRequested ?? false,
  );
  protected readonly synonyms = signal('');
  protected readonly comment = signal('');

  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly stale = signal(false);

  protected readonly drafting = signal(false);
  protected readonly aiNote = signal<string | null>(null);
  protected readonly aiError = signal<string | null>(null);
  protected readonly suggested = signal<string[]>([]);
  protected readonly picked = signal<ReadonlySet<string>>(new Set());

  protected readonly domainOptions = computed(() =>
    flattenTree(domainTree(this.data.domains)).map((n) => ({ id: n.domain.id, label: `${' '.repeat(n.depth)}${n.domain.name}` })),
  );
  protected readonly currentOwner = computed(() => {
    const o = this.start?.owner;
    return o && o.id === this.ownerId() ? o.displayName || o.username : null;
  });

  protected toId(value: string): number | null {
    return value ? Number(value) : null;
  }

  togglePick(synonym: string): void {
    this.picked.update((set) => {
      const next = new Set(set);
      if (next.has(synonym)) next.delete(synonym);
      else next.add(synonym);
      return next;
    });
  }

  draftWithAi(): void {
    const term = this.data.term;
    if (!term || this.drafting()) return;
    this.drafting.set(true);
    this.aiError.set(null);
    this.api.aiDraft(term.id).subscribe({
      next: (draft) => {
        this.drafting.set(false);
        this.definition.set(draft.definition);
        const known = new Set(term.synonyms.map((s) => s.synonym.toLowerCase()));
        this.suggested.set(draft.synonyms.filter((s) => !known.has(s.toLowerCase())));
        this.picked.set(new Set());
        this.aiNote.set(`Drafted by AI${draft.model ? ' (' + draft.model + ')' : ''}. Review and edit it; nothing is saved until you press Save.`);
      },
      error: (e: unknown) => {
        this.drafting.set(false);
        this.aiError.set(aiDraftMessage(e));
      },
    });
  }

  save(): void {
    const name = this.name().trim();
    const definition = this.definition().trim();
    if (!name || !definition) {
      this.error.set(!name ? 'Give the term a name.' : 'Write a definition.');
      return;
    }
    this.saving.set(true);
    this.error.set(null);
    this.stale.set(false);
    const common = {
      name,
      definition,
      domainId: this.domainId(),
      ownerId: this.ownerId(),
      certified: this.certified(),
      comment: this.comment().trim() || null,
    };
    const term = this.data.term;
    const call: Observable<TermView> = term
      ? this.api.updateTerm(term.id, { ...common, expectedVersion: term.version }, { silent: true })
      : this.api.createTerm({ ...common, key: this.key().trim() || null, synonyms: parseSynonyms(this.synonyms()) }, { silent: true });
    call.subscribe({
      next: (saved) => this.addPickedSynonyms(saved).subscribe((final) => this.ref.close(final)),
      error: (e: unknown) => {
        this.saving.set(false);
        if (isStaleVersion(e)) {
          this.stale.set(true);
          this.error.set('Someone else changed this term after you opened it. Close this dialog to reload the term, then make your edit again.');
        } else {
          this.error.set(errorMessage(e));
        }
      },
    });
  }

  /** AI-suggested synonyms the user picked are added after the save; a duplicate is skipped. */
  private addPickedSynonyms(saved: TermView): Observable<TermView> {
    const picked = [...this.picked()];
    if (!picked.length) return of(saved);
    return concat(
      of(saved),
      ...picked.map((s) => this.api.addSynonym(saved.id, s, { silent: true }).pipe(catchError(() => of(null)))),
    ).pipe(last((t): t is TermView => t !== null, saved));
  }
}
