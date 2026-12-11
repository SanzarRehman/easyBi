import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { DatasetApi } from '@core/api/dataset-api.service';
import { CARDINALITIES, Cardinality, DatasetSuggestion, JOIN_TYPES, JoinColumn, JoinType } from '@core/api/models';
import { errorMessage } from '@core/http/api-error';
import { PickedTable, TablePickerComponent } from '@shared/catalog/table-picker.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { ManualJoin, cardinalityLabel } from './dataset-draft';

export interface ManualJoinData {
  /** Tables already in the dataset that the new one can hang under. */
  parents: { alias: string; label: string; columns: string[] }[];
  parentAlias: string;
}

/** Joins a table that no foreign key links: the user names the column pairs, join type and cardinality. */
@Component({
  selector: 'eb-manual-join-dialog',
  imports: [TablePickerComponent, IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); submit()" aria-labelledby="mj-title">
    <div class="eb-dialog__header"><h2 id="mj-title">Join a table by hand</h2></div>
    <div class="eb-dialog__body eb-stack">
      <p class="eb-muted">Use this when no foreign key links the tables. Check the columns carefully: a wrong join silently multiplies or drops rows.</p>
      <div class="eb-field">
        <label for="mj-parent">Join to</label>
        <select id="mj-parent" class="eb-select" [value]="parentAlias()" (change)="parentAlias.set($any($event.target).value)">
          @for (p of data.parents; track p.alias) {
            <option [value]="p.alias" [selected]="p.alias === parentAlias()">{{ p.label }}</option>
          }
        </select>
      </div>
      <div class="eb-field">
        <label for="mj-table">Table to join</label>
        <eb-table-picker inputId="mj-table" [value]="picked()" (valueChange)="picked.set($event)" />
      </div>
      @if (loading()) {
        <eb-spinner [size]="14" />
      } @else if (loadError()) {
        <p class="eb-field__error" role="alert">{{ loadError() }}</p>
      } @else if (child()) {
        <fieldset class="pairs">
          <legend>Matching columns</legend>
          @for (pair of pairs(); track $index; let i = $index) {
            <div class="pair">
              <label class="eb-visually-hidden" [for]="'mj-p' + i">Column of {{ parentAlias() }}</label>
              <select class="eb-select eb-input--sm" [id]="'mj-p' + i" [value]="pair.parentColumn" (change)="setPair(i, 'parentColumn', $any($event.target).value)">
                <option value="" disabled [selected]="!pair.parentColumn">{{ parentAlias() }} column…</option>
                @for (c of parentColumns(); track c) {
                  <option [value]="c" [selected]="c === pair.parentColumn">{{ c }}</option>
                }
              </select>
              <span aria-hidden="true">=</span>
              <label class="eb-visually-hidden" [for]="'mj-c' + i">Column of {{ child()!.table }}</label>
              <select class="eb-select eb-input--sm" [id]="'mj-c' + i" [value]="pair.childColumn" (change)="setPair(i, 'childColumn', $any($event.target).value)">
                <option value="" disabled [selected]="!pair.childColumn">{{ child()!.table }} column…</option>
                @for (c of childColumns(); track c) {
                  <option [value]="c" [selected]="c === pair.childColumn">{{ c }}</option>
                }
              </select>
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="removePair(i)" [disabled]="pairs().length === 1" [attr.aria-label]="'Remove column pair ' + (i + 1)">
                <eb-icon name="x" [size]="14" />
              </button>
            </div>
          }
          <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="addPair()"><eb-icon name="plus" [size]="14" /> Add column pair</button>
        </fieldset>
        <div class="eb-row">
          <div class="eb-field">
            <label for="mj-type">Join type</label>
            <select id="mj-type" class="eb-select" [value]="joinType()" (change)="joinType.set($any($event.target).value)">
              @for (t of joinTypes; track t) {
                <option [value]="t" [selected]="t === joinType()">{{ t === 'LEFT' ? 'Left (keep all rows)' : 'Inner (matching rows only)' }}</option>
              }
            </select>
          </div>
          <div class="eb-field">
            <label for="mj-card">Cardinality</label>
            <select id="mj-card" class="eb-select" [value]="cardinality()" (change)="cardinality.set($any($event.target).value)">
              @for (c of cardinalities; track c) {
                <option [value]="c" [selected]="c === cardinality()">{{ cardLabel(c) }}</option>
              }
            </select>
          </div>
        </div>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="!valid()">Add join</button>
    </div>
  </form>`,
  styles: `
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
    .eb-row .eb-field {
      flex: 1;
    }
  `,
})
export class ManualJoinDialogComponent {
  private readonly api = inject(DatasetApi);
  readonly data = inject<ManualJoinData>(DIALOG_DATA);
  readonly ref = inject<DialogRef<ManualJoin>>(DialogRef);

  protected readonly joinTypes = JOIN_TYPES;
  protected readonly cardinalities = CARDINALITIES;
  protected readonly cardLabel = cardinalityLabel;
  protected readonly parentAlias = signal(this.data.parentAlias);
  protected readonly picked = signal<PickedTable | null>(null);
  protected readonly child = signal<DatasetSuggestion | null>(null);
  protected readonly loading = signal(false);
  protected readonly loadError = signal<string | null>(null);
  protected readonly pairs = signal<JoinColumn[]>([{ parentColumn: '', childColumn: '' }]);
  protected readonly joinType = signal<JoinType>('LEFT');
  protected readonly cardinality = signal<Cardinality>('MANY_TO_ONE');

  protected readonly parentColumns = computed(() => this.data.parents.find((p) => p.alias === this.parentAlias())?.columns ?? []);
  protected readonly childColumns = computed(() => this.child()?.fields.map((f) => f.column) ?? []);
  protected readonly valid = computed(
    () => !!this.child() && this.pairs().every((p) => this.parentColumns().includes(p.parentColumn) && this.childColumns().includes(p.childColumn)),
  );

  constructor() {
    effect(() => {
      const table = this.picked();
      untracked(() => this.load(table));
    });
  }

  private load(table: PickedTable | null): void {
    this.child.set(null);
    this.loadError.set(null);
    if (!table) return;
    this.loading.set(true);
    this.api.suggest(table.id).subscribe({
      next: (s) => {
        this.loading.set(false);
        this.child.set(s);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.loadError.set(errorMessage(e));
      },
    });
  }

  protected setPair(index: number, side: keyof JoinColumn, value: string): void {
    this.pairs.update((list) => list.map((p, i) => (i === index ? { ...p, [side]: value } : p)));
  }

  protected addPair(): void {
    this.pairs.update((list) => [...list, { parentColumn: '', childColumn: '' }]);
  }

  protected removePair(index: number): void {
    this.pairs.update((list) => list.filter((_, i) => i !== index));
  }

  submit(): void {
    const child = this.child();
    if (!child || !this.valid()) return;
    this.ref.close({
      parentAlias: this.parentAlias(),
      child,
      joinColumns: this.pairs(),
      joinType: this.joinType(),
      cardinality: this.cardinality(),
    });
  }
}
