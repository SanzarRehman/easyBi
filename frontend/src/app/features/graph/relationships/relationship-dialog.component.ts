import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { CatalogApi } from '@core/api/catalog-api.service';
import { RelationshipApi } from '@core/api/graph-api.service';
import { REL_CARDINALITIES, RelCardinality, RelationshipItem } from '@core/api/graph-models';
import { errorMessage } from '@core/http/api-error';
import { PickedTable, TablePickerComponent } from '@shared/catalog/table-picker.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Observable } from 'rxjs';
import { CARDINALITY_LABELS } from '../graph-labels';

export interface RelationshipDialogData {
  /** Edit this relationship; absent = create a new one. */
  relationship?: RelationshipItem;
  /** Preselected source table when creating (from a table page). */
  source?: PickedTable | null;
}

interface Pair {
  source: string;
  target: string;
}

type Side = 'source' | 'target';

/**
 * Creates a relationship by hand (tables from the catalog, column pairs, cardinality, note), or edits the columns and
 * cardinality of one. A table may join itself on different columns. Declared keys only allow a cardinality change.
 * Server errors (409 duplicate, 400 type mismatch) are shown in the dialog.
 */
@Component({
  selector: 'eb-relationship-dialog',
  imports: [TablePickerComponent, IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); submit()" aria-labelledby="rel-dialog-title">
    <div class="eb-dialog__header"><h2 id="rel-dialog-title">{{ editing ? 'Edit relationship' : 'New relationship' }}</h2></div>
    <div class="eb-dialog__body eb-stack">
      @if (!editing) {
        <p class="eb-muted">Join two tables on matching columns. It is saved as verified and defined by hand. A table can join itself on different columns (an employee's manager_id to id).</p>
      }
      <div class="sides">
        <div class="eb-field">
          <label for="rel-source">From table (many side)</label>
          @if (editing) {
            <p class="fixed eb-mono" id="rel-source">{{ data.relationship!.source.schema }}.{{ data.relationship!.source.table }}</p>
          } @else {
            <eb-table-picker inputId="rel-source" [value]="source()" (valueChange)="source.set($event)" />
          }
        </div>
        <div class="eb-field">
          <label for="rel-target">To table (one side)</label>
          @if (editing) {
            <p class="fixed eb-mono" id="rel-target">{{ data.relationship!.target.schema }}.{{ data.relationship!.target.table }}</p>
          } @else {
            <eb-table-picker inputId="rel-target" [value]="target()" (valueChange)="target.set($event)" />
          }
        </div>
      </div>
      @if (loading()) {
        <eb-spinner [size]="14" label="Loading columns" />
      } @else if (loadError()) {
        <p class="eb-field__error" role="alert">{{ loadError() }}</p>
      } @else if (sourceColumns().length && targetColumns().length) {
        <fieldset class="pairs" [disabled]="columnsLocked">
          <legend>Matching columns</legend>
          @if (columnsLocked) {
            <p class="eb-subtle small">Declared by a foreign key: only the cardinality can change.</p>
          }
          @for (pair of pairs(); track $index; let i = $index) {
            <div class="pair">
              <label class="eb-visually-hidden" [for]="'rel-s' + i">From column {{ i + 1 }}</label>
              <select class="eb-select eb-input--sm" [id]="'rel-s' + i" (change)="setPair(i, 'source', $any($event.target).value)">
                <option value="" disabled [selected]="!pair.source">From column…</option>
                @for (c of sourceColumns(); track c) {
                  <option [value]="c" [selected]="c === pair.source">{{ c }}</option>
                }
              </select>
              <span aria-hidden="true">=</span>
              <label class="eb-visually-hidden" [for]="'rel-t' + i">To column {{ i + 1 }}</label>
              <select class="eb-select eb-input--sm" [id]="'rel-t' + i" (change)="setPair(i, 'target', $any($event.target).value)">
                <option value="" disabled [selected]="!pair.target">To column…</option>
                @for (c of targetColumns(); track c) {
                  <option [value]="c" [selected]="c === pair.target">{{ c }}</option>
                }
              </select>
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="removePair(i)" [disabled]="pairs().length === 1" [attr.aria-label]="'Remove column pair ' + (i + 1)">
                <eb-icon name="x" [size]="14" />
              </button>
            </div>
          }
          <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm add" (click)="addPair()"><eb-icon name="plus" [size]="14" /> Add column pair</button>
        </fieldset>
      }
      <div class="eb-field">
        <label for="rel-card">Cardinality</label>
        <select id="rel-card" class="eb-select" (change)="cardinality.set($any($event.target).value)">
          @for (c of cardinalities; track c) {
            <option [value]="c" [selected]="c === cardinality()">{{ cardLabels[c] }}</option>
          }
        </select>
      </div>
      @if (!editing) {
        <div class="eb-field">
          <label for="rel-note">Note (optional)</label>
          <textarea id="rel-note" class="eb-textarea" rows="2" maxlength="500" [value]="note()" (input)="note.set($any($event.target).value)"></textarea>
        </div>
      }
      @if (problem()) {
        <p class="eb-field__error" role="alert" data-test="rel-dialog-error">{{ problem() }}</p>
      }
      @if (error()) {
        <div class="eb-banner eb-banner--danger" role="alert" data-test="rel-dialog-server-error">
          <eb-icon name="alert" />
          <div class="eb-banner__body">{{ error() }}</div>
        </div>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="!valid() || saving()">
        @if (saving()) {
          <eb-spinner [size]="12" />
        }
        {{ editing ? 'Save changes' : 'Create relationship' }}
      </button>
    </div>
  </form>`,
  styles: `
    .sides {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--eb-space-3);
    }
    .fixed {
      margin: 0;
      padding: var(--eb-space-1) var(--eb-space-2);
      border-radius: var(--eb-radius);
      background: var(--eb-surface-2);
    }
    .pairs {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
      margin: 0;
      padding: var(--eb-space-2) var(--eb-space-3);
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius);
    }
    legend {
      padding: 0 var(--eb-space-1);
      font-weight: var(--eb-fw-medium);
    }
    .pair {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      select {
        flex: 1;
        min-width: 0;
      }
    }
    .add {
      align-self: flex-start;
    }
    .small {
      margin: 0;
      font-size: var(--eb-fs-sm);
    }
  `,
})
export class RelationshipDialogComponent {
  private readonly catalog = inject(CatalogApi);
  private readonly api = inject(RelationshipApi);
  readonly data = inject<RelationshipDialogData>(DIALOG_DATA);
  readonly ref = inject<DialogRef<RelationshipItem>>(DialogRef);

  protected readonly editing = !!this.data.relationship;
  /** Declared (foreign key) relationships: only the cardinality can change. */
  protected readonly columnsLocked = this.data.relationship?.method === 'DATABASE_CONSTRAINT';
  protected readonly cardinalities = REL_CARDINALITIES;
  protected readonly cardLabels = CARDINALITY_LABELS;

  protected readonly source = signal<PickedTable | null>(this.initialTable('source'));
  protected readonly target = signal<PickedTable | null>(this.initialTable('target'));
  protected readonly sourceColumns = signal<string[]>([]);
  protected readonly targetColumns = signal<string[]>([]);
  private readonly loadingSides = signal<Set<Side>>(new Set());
  protected readonly loading = computed(() => this.loadingSides().size > 0);
  protected readonly loadError = signal<string | null>(null);
  protected readonly pairs = signal<Pair[]>(this.initialPairs());
  protected readonly cardinality = signal<RelCardinality>(this.data.relationship?.cardinality ?? 'MANY_TO_ONE');
  protected readonly note = signal('');
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);

  /** A reason the form cannot be sent yet, shown under the columns. */
  protected readonly problem = computed(() => {
    const s = this.source();
    const t = this.target();
    if (!s || !t) return null;
    if (!this.sourceColumns().length || !this.targetColumns().length) return null;
    const pairs = this.pairs();
    if (s.id === t.id && pairs.some((p) => p.source && p.source === p.target)) {
      return 'A column cannot join itself: pick different columns to join a table to itself.';
    }
    const keys = pairs.map((p) => `${p.source}=${p.target}`);
    if (new Set(keys).size !== keys.length) return 'The same column pair is listed twice.';
    return null;
  });

  protected readonly valid = computed(() => {
    if (!this.source() || !this.target() || this.problem()) return false;
    const sc = this.sourceColumns();
    const tc = this.targetColumns();
    return this.pairs().every((p) => sc.includes(p.source) && tc.includes(p.target));
  });

  constructor() {
    effect(() => {
      const table = this.source();
      untracked(() => this.loadColumns('source', table));
    });
    effect(() => {
      const table = this.target();
      untracked(() => this.loadColumns('target', table));
    });
  }

  private initialTable(side: Side): PickedTable | null {
    const rel = this.data.relationship;
    if (rel) return { id: rel[side].tableId, schema: rel[side].schema, name: rel[side].table };
    return side === 'source' ? (this.data.source ?? null) : null;
  }

  private initialPairs(): Pair[] {
    const rel = this.data.relationship;
    if (!rel) return [{ source: '', target: '' }];
    return rel.source.columns.map((c, i) => ({ source: c, target: rel.target.columns[i] ?? '' }));
  }

  private loadColumns(side: Side, table: PickedTable | null): void {
    const columns = side === 'source' ? this.sourceColumns : this.targetColumns;
    columns.set([]);
    this.loadError.set(null);
    if (!this.editing) {
      // A new table: clear that side of every pair.
      this.pairs.update((pairs) => pairs.map((p) => ({ ...p, [side]: '' })));
    }
    if (!table) return;
    this.loadingSides.update((s) => new Set(s).add(side));
    this.catalog.table(table.id).subscribe({
      next: (detail) => {
        columns.set(detail.columns.map((c) => c.name));
        this.doneLoading(side);
      },
      error: (e: unknown) => {
        this.loadError.set(`Could not read the columns of ${table.name}: ${errorMessage(e)}`);
        this.doneLoading(side);
      },
    });
  }

  private doneLoading(side: Side): void {
    this.loadingSides.update((s) => {
      const next = new Set(s);
      next.delete(side);
      return next;
    });
  }

  setPair(index: number, side: Side, value: string): void {
    this.pairs.update((pairs) => pairs.map((p, i) => (i === index ? { ...p, [side]: value } : p)));
  }

  addPair(): void {
    this.pairs.update((pairs) => [...pairs, { source: '', target: '' }]);
  }

  removePair(index: number): void {
    this.pairs.update((pairs) => (pairs.length > 1 ? pairs.filter((_, i) => i !== index) : pairs));
  }

  submit(): void {
    if (!this.valid() || this.saving()) return;
    const pairs = this.pairs();
    const rel = this.data.relationship;
    let call: Observable<RelationshipItem>;
    if (rel) {
      call = this.api.update(
        rel.id,
        this.columnsLocked
          ? { cardinality: this.cardinality() }
          : { sourceColumns: pairs.map((p) => p.source), targetColumns: pairs.map((p) => p.target), cardinality: this.cardinality() },
        { silent: true },
      );
    } else {
      call = this.api.create(
        {
          sourceTableId: this.source()!.id,
          sourceColumns: pairs.map((p) => p.source),
          targetTableId: this.target()!.id,
          targetColumns: pairs.map((p) => p.target),
          cardinality: this.cardinality(),
          note: this.note().trim() || null,
        },
        { silent: true },
      );
    }
    this.saving.set(true);
    this.error.set(null);
    call.subscribe({
      next: (saved) => {
        this.saving.set(false);
        this.ref.close(saved);
      },
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
