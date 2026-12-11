import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { HavingOperator, QueryHaving, QueryTopN, TopDirection } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import {
  DimensionChoice,
  HAVING_OPERATORS,
  MAX_HAVING,
  MAX_TOP_N,
  MeasureChoice,
  havingProblem,
  havingValueCount,
  othersUnavailable,
  targetOf,
  targetValue,
  topNProblem,
} from '../report-analytics';

/**
 * The second stage of filtering, on the aggregated rows: "Totals" (HAVING: a value of the visual compared with a
 * number) and "Top N" (top or bottom N by a value, optionally within each group, with the rest folded into an
 * "Others" row when the server allows it). Incomplete settings stay in the draft and are left out of the query;
 * server errors placed on a condition or on the top N show under it.
 */
@Component({
  selector: 'eb-totals-panel',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<section class="block" aria-labelledby="totals-title" data-test="totals">
      <h3 class="sub" id="totals-title">Totals <span class="eb-subtle eb-num">{{ having().length }}</span></h3>
      <p class="eb-subtle hint">Keep only the groups whose total meets a condition (for example, more than 100 tasks).</p>
      @for (h of having(); track $index; let i = $index) {
        @let problem = problemOf(h);
        <div class="cond" [attr.data-test]="'having-' + i">
          <label class="eb-visually-hidden" [for]="'having-field-' + i">Value of condition {{ i + 1 }}</label>
          <select class="eb-select eb-input--sm" [id]="'having-field-' + i" [value]="valueOf(h)" (change)="setHaving(i, { target: $any($event.target).value })" [disabled]="!canEdit()">
            @if (!known(h)) {
              <option value="" selected disabled>Pick a value…</option>
            }
            @for (m of measures(); track m.value) {
              <option [value]="m.value" [selected]="m.value === valueOf(h)">{{ m.label }}</option>
            }
          </select>
          <div class="cond-row">
            <label class="eb-visually-hidden" [for]="'having-op-' + i">Operator of condition {{ i + 1 }}</label>
            <select class="eb-select eb-input--sm" [id]="'having-op-' + i" [value]="h.operator" (change)="setHaving(i, { operator: $any($event.target).value })" [disabled]="!canEdit()">
              @for (o of operators; track o.value) {
                <option [value]="o.value" [selected]="o.value === h.operator">{{ o.label }}</option>
              }
            </select>
            @for (n of valueSlots(h); track n) {
              <label class="eb-visually-hidden" [for]="'having-value-' + i + '-' + n">{{ n === 0 ? 'Value' : 'Second value' }} of condition {{ i + 1 }}</label>
              <input class="eb-input eb-input--sm num" type="number" step="any" [id]="'having-value-' + i + '-' + n" [value]="valueText(h, n)"
                (input)="setValue(i, n, $any($event.target).value)" [readOnly]="!canEdit()" [attr.aria-invalid]="!!errors()[i]" />
            }
            <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="removeHaving(i)" [attr.aria-label]="'Remove condition ' + (i + 1)" [disabled]="!canEdit()">
              <eb-icon name="x" [size]="14" />
            </button>
          </div>
          @if (errors()[i]; as message) {
            <span class="error" data-test="having-error" role="alert">{{ message }}</span>
          } @else if (problem) {
            <span class="eb-subtle note">{{ problem }} — not applied yet.</span>
          } @else if (isPercent(h)) {
            <span class="eb-subtle note">Percentages are fractions: 0.25 = 25%.</span>
          }
        </div>
      }
      @if (canEdit() && having().length < maxHaving) {
        <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm add" (click)="addHaving()" [disabled]="!measures().length" data-test="add-having">
          <eb-icon name="plus" [size]="14" /> Add a condition on a total
        </button>
      }
    </section>

    <section class="block" aria-labelledby="topn-title" data-test="top-n">
      <div class="title-row">
        <h3 class="sub" id="topn-title">Top N</h3>
        <label class="eb-switch">
          <input type="checkbox" role="switch" [checked]="!!topN()" (change)="toggleTopN($any($event.target).checked)" [disabled]="!canEdit() || !dimensions().length" data-test="top-n-switch" />
          <span class="eb-visually-hidden">Show only the top or bottom rows</span>
        </label>
      </div>
      @if (topN(); as t) {
        <div class="topn">
          <div class="cond-row">
            <label class="eb-visually-hidden" for="topn-direction">Top or bottom</label>
            <select id="topn-direction" class="eb-select eb-input--sm" [value]="t.direction ?? 'TOP'" (change)="setTopN({ direction: $any($event.target).value })" [disabled]="!canEdit()">
              <option value="TOP" [selected]="(t.direction ?? 'TOP') === 'TOP'">Top</option>
              <option value="BOTTOM" [selected]="t.direction === 'BOTTOM'">Bottom</option>
            </select>
            <label class="eb-visually-hidden" for="topn-n">Number of rows</label>
            <input id="topn-n" class="eb-input eb-input--sm num" type="number" min="1" [max]="maxTopN" [value]="t.n" (input)="setTopN({ n: +$any($event.target).value })" [readOnly]="!canEdit()" />
          </div>
          <div class="eb-field">
            <label for="topn-by">By</label>
            <select id="topn-by" class="eb-select eb-input--sm" [value]="valueOf(t)" (change)="setTopN(targetOfValue($any($event.target).value))" [disabled]="!canEdit()">
              @if (!known(t)) {
                <option value="" selected disabled>Pick a value…</option>
              }
              @for (m of measures(); track m.value) {
                <option [value]="m.value" [selected]="m.value === valueOf(t)">{{ m.label }}</option>
              }
            </select>
          </div>
          <div class="eb-field">
            <label for="topn-within">For each</label>
            <select id="topn-within" class="eb-select eb-input--sm" [value]="t.partitionBy?.[0] ?? ''" (change)="setWithin($any($event.target).value)" [disabled]="!canEdit() || dimensions().length < 2">
              <option value="" [selected]="!t.partitionBy?.length">Overall</option>
              @for (d of dimensions(); track d.value) {
                <option [value]="d.value" [selected]="d.value === t.partitionBy?.[0]">{{ d.label }}</option>
              }
            </select>
          </div>
          <label class="eb-switch others">
            <input type="checkbox" role="switch" [checked]="!!t.others && !othersReason()" (change)="setTopN({ others: $any($event.target).checked })"
              [disabled]="!canEdit() || !!othersReason()" aria-describedby="topn-others-hint" data-test="top-n-others" />
            Group the rest as “Others”
          </label>
          <span class="eb-subtle note" id="topn-others-hint">{{ othersReason() ?? 'Sums and counts add up; other values are left empty.' }}</span>
          @if (topNError(); as message) {
            <span class="error" data-test="top-n-error" role="alert">{{ message }}</span>
          } @else if (topNIssue()) {
            <span class="eb-subtle note">{{ topNIssue() }} — not applied yet.</span>
          }
        </div>
      } @else if (!dimensions().length) {
        <p class="eb-subtle hint">Add a field to the axis to rank its values.</p>
      }
    </section>`,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-3);
    }
    .block {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
    }
    .sub {
      margin: var(--eb-space-2) 0 0;
      font-size: var(--eb-fs-sm);
      color: var(--eb-text-2);
    }
    .title-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      .sub {
        margin: 0;
      }
    }
    .hint {
      margin: 0;
      font-size: var(--eb-fs-xs);
    }
    .cond,
    .topn {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
      padding: var(--eb-space-2);
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius);
    }
    .cond-row {
      display: flex;
      gap: var(--eb-space-1);
      select {
        flex: 1;
        min-width: 0;
      }
    }
    .num {
      width: 84px;
      flex: 0 0 auto;
    }
    .others {
      font-size: var(--eb-fs-sm);
    }
    .note {
      font-size: var(--eb-fs-xs);
    }
    .error {
      color: var(--eb-danger);
      font-size: var(--eb-fs-xs);
    }
    .add {
      align-self: flex-start;
    }
  `,
})
export class TotalsPanelComponent {
  readonly having = input.required<readonly QueryHaving[]>();
  readonly topN = input<QueryTopN | null>(null);
  readonly measures = input.required<readonly MeasureChoice[]>();
  readonly dimensions = input.required<readonly DimensionChoice[]>();
  /** Server errors by HAVING index, and on the top N. */
  readonly errors = input<Readonly<Record<number, string>>>({});
  readonly topNError = input<string | null>(null);
  readonly canEdit = input(true);
  readonly havingChange = output<QueryHaving[]>();
  readonly topNChange = output<QueryTopN | null>();

  protected readonly operators = HAVING_OPERATORS;
  protected readonly maxHaving = MAX_HAVING;
  protected readonly maxTopN = MAX_TOP_N;

  protected readonly othersReason = computed(() => {
    const t = this.topN();
    return othersUnavailable(this.dimensions().length, !!t?.partitionBy?.length);
  });
  protected readonly topNIssue = computed(() => {
    const t = this.topN();
    return t ? topNProblem(t, this.measures(), this.dimensions()) : null;
  });

  protected valueOf(t: { field: string | null; aggregation?: QueryHaving['aggregation'] }): string {
    return this.known(t) ? targetValue(t) : '';
  }

  protected known(t: { field: string | null; aggregation?: QueryHaving['aggregation'] }): boolean {
    return this.measures().some((m) => m.value === targetValue(t));
  }

  protected problemOf(h: QueryHaving): string | null {
    return havingProblem(h, this.measures());
  }

  protected valueSlots(h: QueryHaving): number[] {
    return Array.from({ length: havingValueCount(h.operator) }, (_, i) => i);
  }

  protected valueText(h: QueryHaving, slot: number): string {
    const v = h.values[slot];
    return v === undefined || v === null ? '' : String(v);
  }

  protected isPercent(h: QueryHaving): boolean {
    return !!h.field && /__(percent_of_total|[a-z_]*percent_change)$/.test(h.field);
  }

  protected targetOfValue(value: string): Partial<QueryTopN> {
    return targetOf(value);
  }

  addHaving(): void {
    const first = this.measures()[0];
    if (!first) return;
    this.havingChange.emit([...this.having(), { ...targetOf(first.value), operator: 'GT', values: [] }]);
  }

  setHaving(index: number, patch: { target?: string; operator?: HavingOperator }): void {
    this.havingChange.emit(
      this.having().map((h, i) => {
        if (i !== index) return h;
        const next: QueryHaving = { ...h, ...(patch.target !== undefined ? targetOf(patch.target) : {}), ...(patch.operator ? { operator: patch.operator } : {}) };
        return { ...next, values: next.values.slice(0, havingValueCount(next.operator)) };
      }),
    );
  }

  setValue(index: number, slot: number, value: string): void {
    this.havingChange.emit(
      this.having().map((h, i) => {
        if (i !== index) return h;
        const values = [...h.values];
        values[slot] = value;
        return { ...h, values };
      }),
    );
  }

  removeHaving(index: number): void {
    this.havingChange.emit(this.having().filter((_, i) => i !== index));
  }

  toggleTopN(on: boolean): void {
    if (!on) {
      this.topNChange.emit(null);
      return;
    }
    const first = this.measures()[0];
    this.topNChange.emit({ ...targetOf(first?.value ?? '__rows__'), n: 10, direction: 'TOP' as TopDirection, partitionBy: [], others: false });
  }

  setTopN(patch: Partial<QueryTopN>): void {
    const t = this.topN();
    if (t) this.topNChange.emit({ ...t, ...patch });
  }

  setWithin(value: string): void {
    this.setTopN({ partitionBy: value ? [value] : [], ...(value ? { others: false } : {}) });
  }
}
