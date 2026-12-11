import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { DatasetApi } from '@core/api/dataset-api.service';
import {
  CARDINALITIES,
  Cardinality,
  DatasetSuggestion,
  JoinColumn,
  JoinType,
  MANUAL_JOIN_TYPES,
  RANGE_OPERATORS,
  RangeCondition,
  RangeOperator,
} from '@core/api/models';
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

/**
 * Joins a table that no foreign key links: the user names the join type, the column pairs and/or range conditions
 * (INNER and LEFT only), and the cardinality. A CROSS join takes no conditions; a FULL join takes column pairs only.
 */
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
        <div class="eb-row">
          <div class="eb-field">
            <label for="mj-type">Join type</label>
            <select id="mj-type" class="eb-select" [value]="joinType()" (change)="joinType.set($any($event.target).value)">
              @for (t of joinTypes; track t) {
                <option [value]="t" [selected]="t === joinType()">{{ typeText[t] }}</option>
              }
            </select>
          </div>
          @if (joinType() !== 'CROSS') {
            <div class="eb-field">
              <label for="mj-card">Cardinality</label>
              <select id="mj-card" class="eb-select" [value]="cardinality()" (change)="cardinality.set($any($event.target).value)">
                @for (c of cardinalities; track c) {
                  <option [value]="c" [selected]="c === cardinality()">{{ cardLabel(c) }}</option>
                }
              </select>
            </div>
          }
        </div>
        @if (joinType() === 'CROSS') {
          <p class="eb-subtle" data-test="mj-cross-hint">Every {{ parentAlias() }} row is repeated once per {{ child()!.table }} row. Only small tables can be cross joined (1,000 rows unless your administrator changed it).</p>
        } @else {
          @if (joinType() === 'FULL') {
            <p class="eb-subtle" data-test="mj-full-hint">Keeps the rows of both tables that have no match. A full outer join matches on columns only, and no table can be joined below it.</p>
          }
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
                <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="removePair(i)" [disabled]="conditionCount() <= 1" [attr.aria-label]="'Remove column pair ' + (i + 1)">
                  <eb-icon name="x" [size]="14" />
                </button>
              </div>
            }
            <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="addPair()"><eb-icon name="plus" [size]="14" /> Add column pair</button>
          </fieldset>
          @if (joinType() !== 'FULL') {
            <fieldset class="pairs" data-test="mj-ranges">
              <legend>Range conditions</legend>
              <p class="eb-subtle hint">For validity periods and rate tables: compare numbers, or dates and timestamps. "Between" includes the start; an empty end means "still valid".</p>
              @for (r of ranges(); track $index; let i = $index) {
                <div class="pair">
                  <label class="eb-visually-hidden" [for]="'mj-rp' + i">Column of {{ parentAlias() }}</label>
                  <select class="eb-select eb-input--sm" [id]="'mj-rp' + i" [value]="r.parentColumn" (change)="setRange(i, { parentColumn: $any($event.target).value })">
                    <option value="" disabled [selected]="!r.parentColumn">{{ parentAlias() }} column…</option>
                    @for (c of parentColumns(); track c) {
                      <option [value]="c" [selected]="c === r.parentColumn">{{ c }}</option>
                    }
                  </select>
                  <label class="eb-visually-hidden" [for]="'mj-ro' + i">Comparison {{ i + 1 }}</label>
                  <select class="eb-select eb-input--sm op" [id]="'mj-ro' + i" [value]="r.operator" (change)="setOperator(i, $any($event.target).value)">
                    @for (o of operators; track o) {
                      <option [value]="o" [selected]="o === r.operator">{{ operatorText[o] }}</option>
                    }
                  </select>
                  <label class="eb-visually-hidden" [for]="'mj-rc' + i">{{ r.operator === 'BETWEEN' ? 'Start column' : 'Column' }} of {{ child()!.table }}</label>
                  <select class="eb-select eb-input--sm" [id]="'mj-rc' + i" [value]="r.childColumn" (change)="setRange(i, { childColumn: $any($event.target).value })">
                    <option value="" disabled [selected]="!r.childColumn">{{ r.operator === 'BETWEEN' ? 'start…' : child()!.table + ' column…' }}</option>
                    @for (c of rangeColumns(); track c) {
                      <option [value]="c" [selected]="c === r.childColumn">{{ c }}</option>
                    }
                  </select>
                  @if (r.operator === 'BETWEEN') {
                    <span aria-hidden="true">and</span>
                    <label class="eb-visually-hidden" [for]="'mj-re' + i">End column of {{ child()!.table }}</label>
                    <select class="eb-select eb-input--sm" [id]="'mj-re' + i" [value]="r.childEndColumn ?? ''" (change)="setRange(i, { childEndColumn: $any($event.target).value })">
                      <option value="" disabled [selected]="!r.childEndColumn">end…</option>
                      @for (c of rangeColumns(); track c) {
                        <option [value]="c" [selected]="c === r.childEndColumn">{{ c }}</option>
                      }
                    </select>
                    <label class="incl"><input type="checkbox" [id]="'mj-ri' + i" [checked]="!!r.endInclusive" (change)="setRange(i, { endInclusive: $any($event.target).checked })" /> end included</label>
                  }
                  <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="removeRange(i)" [disabled]="conditionCount() <= 1" [attr.aria-label]="'Remove range condition ' + (i + 1)">
                    <eb-icon name="x" [size]="14" />
                  </button>
                </div>
              }
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="addRange()"><eb-icon name="plus" [size]="14" /> Add range condition</button>
            </fieldset>
          }
        }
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
    .pair .op {
      flex: 0 0 auto;
      width: auto;
    }
    .incl {
      display: flex;
      align-items: center;
      gap: var(--eb-space-1);
      white-space: nowrap;
      font-size: var(--eb-fs-sm);
    }
    .hint {
      margin: 0;
      font-size: var(--eb-fs-sm);
    }
  `,
})
export class ManualJoinDialogComponent {
  private readonly api = inject(DatasetApi);
  readonly data = inject<ManualJoinData>(DIALOG_DATA);
  readonly ref = inject<DialogRef<ManualJoin>>(DialogRef);

  protected readonly joinTypes = MANUAL_JOIN_TYPES;
  protected readonly operators = RANGE_OPERATORS;
  protected readonly typeText: Record<JoinType, string> = {
    LEFT: 'Left (keep all rows)',
    INNER: 'Inner (matching rows only)',
    FULL: 'Full outer (keep unmatched rows of both)',
    CROSS: 'Cross (every row with every row)',
  };
  protected readonly operatorText: Record<RangeOperator, string> = { BETWEEN: 'between', LT: '<', LTE: '<=', GT: '>', GTE: '>=' };
  protected readonly cardinalities = CARDINALITIES;
  protected readonly cardLabel = cardinalityLabel;
  protected readonly parentAlias = signal(this.data.parentAlias);
  protected readonly picked = signal<PickedTable | null>(null);
  protected readonly child = signal<DatasetSuggestion | null>(null);
  protected readonly loading = signal(false);
  protected readonly loadError = signal<string | null>(null);
  protected readonly pairs = signal<JoinColumn[]>([{ parentColumn: '', childColumn: '' }]);
  protected readonly ranges = signal<RangeCondition[]>([]);
  protected readonly joinType = signal<JoinType>('LEFT');
  protected readonly cardinality = signal<Cardinality>('MANY_TO_ONE');

  protected readonly parentColumns = computed(() => this.data.parents.find((p) => p.alias === this.parentAlias())?.columns ?? []);
  protected readonly childColumns = computed(() => this.child()?.fields.map((f) => f.column) ?? []);
  /** Columns of the joined table that can be compared as ranges: numbers, dates and timestamps. */
  protected readonly rangeColumns = computed(
    () => this.child()?.fields.filter((f) => f.dataType === 'NUMBER' || f.dataType === 'DATE' || f.dataType === 'TIMESTAMP').map((f) => f.column) ?? [],
  );
  /** Range conditions that count for the chosen join type (FULL and CROSS take none). */
  private readonly activeRanges = computed(() => (this.joinType() === 'LEFT' || this.joinType() === 'INNER' ? this.ranges() : []));
  protected readonly conditionCount = computed(() => this.pairs().length + this.activeRanges().length);
  protected readonly valid = computed(() => {
    if (!this.child()) return false;
    if (this.joinType() === 'CROSS') return true;
    const parent = this.parentColumns();
    const pairsOk = this.pairs().every((p) => parent.includes(p.parentColumn) && this.childColumns().includes(p.childColumn));
    const ranges = this.rangeColumns();
    const rangesOk = this.activeRanges().every(
      (r) => parent.includes(r.parentColumn) && ranges.includes(r.childColumn) && (r.operator !== 'BETWEEN' || ranges.includes(r.childEndColumn ?? '')),
    );
    const keyed = this.joinType() !== 'FULL' || this.pairs().length > 0;
    return pairsOk && rangesOk && keyed && this.conditionCount() > 0;
  });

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

  protected addRange(): void {
    this.ranges.update((list) => [...list, { parentColumn: '', operator: 'BETWEEN', childColumn: '', childEndColumn: '', endInclusive: false }]);
  }

  protected setRange(index: number, patch: Partial<RangeCondition>): void {
    this.ranges.update((list) => list.map((r, i) => (i === index ? { ...r, ...patch } : r)));
  }

  /** Only BETWEEN has an end column. */
  protected setOperator(index: number, operator: RangeOperator): void {
    this.setRange(index, operator === 'BETWEEN' ? { operator, childEndColumn: '', endInclusive: false } : { operator, childEndColumn: null, endInclusive: null });
  }

  protected removeRange(index: number): void {
    this.ranges.update((list) => list.filter((_, i) => i !== index));
  }

  submit(): void {
    const child = this.child();
    if (!child || !this.valid()) return;
    const cross = this.joinType() === 'CROSS';
    this.ref.close({
      parentAlias: this.parentAlias(),
      child,
      joinColumns: cross ? [] : this.pairs(),
      joinType: this.joinType(),
      cardinality: cross ? 'ONE_TO_MANY' : this.cardinality(),
      rangeConditions: this.activeRanges().map((r) => (r.operator === 'BETWEEN' ? { ...r, endInclusive: !!r.endInclusive } : { ...r, childEndColumn: null, endInclusive: null })),
    });
  }
}
