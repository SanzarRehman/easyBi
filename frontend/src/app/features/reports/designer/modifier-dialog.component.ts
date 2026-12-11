import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MeasureModifier, ModifierType, SortDirection } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import {
  DEFAULT_PERIODS,
  MAX_PERIODS,
  MIN_PERIODS,
  MODIFIER_GROUPS,
  cleanModifier,
  isPartitioned,
  isPercentResult,
  isRanking,
  modifierShortLabel,
  modifierUnavailable,
} from '@shared/query/modifiers';
import { DimensionChoice } from '../report-analytics';

export interface ModifierDialogData {
  /** The measure's label ("Sum of Amount"). */
  measure: string;
  modifier: MeasureModifier | null;
  numeric: boolean;
  /** Dimensions of the query (result column names) and which of them are dates. */
  dimensions: readonly DimensionChoice[];
  dateDimensions: readonly string[];
}

/** undefined = cancelled; `modifier: null` = no calculation. */
export interface ModifierDialogResult {
  modifier: MeasureModifier | null;
}

const HELP: Record<ModifierType, string> = {
  PERCENT_OF_TOTAL: 'Each value as a share of the total (or of the total within a group).',
  RUNNING_TOTAL: 'Adds up the values along the axis.',
  RANK: 'Position of each value: 1 is the highest (ties share a rank and leave gaps).',
  DENSE_RANK: 'Like rank, without gaps after ties.',
  MOVING_AVERAGE: 'Average of this value and the ones before it.',
  PREVIOUS_PERIOD_VALUE: 'The value of the period before.',
  PREVIOUS_PERIOD_DIFFERENCE: 'This period minus the period before.',
  PREVIOUS_PERIOD_PERCENT_CHANGE: 'Change from the period before, in %.',
  LAST_YEAR_VALUE: 'The value of the same period a year earlier (52 weeks for weeks).',
  LAST_YEAR_DIFFERENCE: 'This period minus the same period last year.',
  LAST_YEAR_PERCENT_CHANGE: 'Change from the same period last year, in %.',
};

/**
 * "Show value as" with every option: the calculation, the group a percent of total or rank runs within, the
 * dimension a running total / moving average / comparison runs along (automatic by default: the server picks the
 * date dimension, or the only one), the rank direction and the moving average window.
 */
@Component({
  selector: 'eb-modifier-dialog',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); submit()" aria-labelledby="modifier-title" data-test="modifier-dialog">
    <div class="eb-dialog__header">
      <eb-icon name="sliders" />
      <h2 id="modifier-title">Show {{ data.measure }} as</h2>
    </div>
    <div class="eb-dialog__body eb-stack">
      <fieldset class="types">
        <legend class="eb-visually-hidden">Calculation</legend>
        <label class="eb-check">
          <input type="radio" name="modifier-type" value="" [checked]="type() === null" (change)="type.set(null)" /> No calculation
        </label>
        @for (g of groups; track g.label) {
          <div class="group">
            <span class="group-label">{{ g.label }}</span>
            @for (t of g.types; track t) {
              @let reason = unavailable(t);
              <label class="eb-check" [class.off]="!!reason" [title]="reason ?? help[t]">
                <input type="radio" name="modifier-type" [value]="t" [checked]="type() === t" [disabled]="!!reason" (change)="type.set(t)" [attr.data-modifier]="t" />
                {{ label(t) }}
                @if (reason) {
                  <span class="eb-subtle reason">{{ reason }}</span>
                }
              </label>
            }
          </div>
        }
      </fieldset>

      @if (type(); as t) {
        <p class="eb-subtle help">{{ help[t] }}@if (percent(t)) { Shown as a percentage. }</p>
        <div class="options">
          @if (partitioned(t)) {
            <div class="eb-field">
              <label for="modifier-within">Within</label>
              <select id="modifier-within" class="eb-select" [value]="within()" (change)="within.set($any($event.target).value)">
                <option value="" [selected]="!within()">{{ ranking(t) ? 'All rows' : 'The grand total' }}</option>
                @for (d of data.dimensions; track d.value) {
                  <option [value]="d.value" [selected]="d.value === within()">Each {{ d.label }}</option>
                }
              </select>
            </div>
          } @else {
            <div class="eb-field">
              <label for="modifier-along">Along</label>
              <select id="modifier-along" class="eb-select" [value]="along()" (change)="along.set($any($event.target).value)">
                <option value="" [selected]="!along()">Automatic</option>
                @for (d of alongChoices(); track d.value) {
                  <option [value]="d.value" [selected]="d.value === along()">{{ d.label }}</option>
                }
              </select>
              <span class="eb-field__hint">Automatic uses the date on the axis, or the only field there.</span>
            </div>
          }
          @if (ranking(t)) {
            <div class="eb-field">
              <label for="modifier-direction">Rank 1 is</label>
              <select id="modifier-direction" class="eb-select" [value]="direction()" (change)="direction.set($any($event.target).value)">
                <option value="DESC" [selected]="direction() === 'DESC'">The highest value</option>
                <option value="ASC" [selected]="direction() === 'ASC'">The lowest value</option>
              </select>
            </div>
          }
          @if (t === 'MOVING_AVERAGE') {
            <div class="eb-field">
              <label for="modifier-periods">Periods</label>
              <input id="modifier-periods" class="eb-input" type="number" [min]="minPeriods" [max]="maxPeriods" [value]="periods()" (input)="periods.set(+$any($event.target).value)"
                [attr.aria-invalid]="!periodsOk()" />
              @if (!periodsOk()) {
                <span class="eb-field__error">From {{ minPeriods }} to {{ maxPeriods }}.</span>
              }
            </div>
          }
        </div>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="!periodsOk()" data-test="modifier-apply">Apply</button>
    </div>
  </form>`,
  styles: `
    .types {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
      margin: 0;
      padding: 0;
      border: 0;
    }
    .group {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
      margin-top: var(--eb-space-2);
    }
    .group-label {
      font-size: var(--eb-fs-xs);
      font-weight: var(--eb-fw-semibold);
      color: var(--eb-text-3);
      text-transform: uppercase;
      letter-spacing: 0.04em;
    }
    .off {
      color: var(--eb-text-3);
      cursor: not-allowed;
    }
    .reason {
      font-size: var(--eb-fs-xs);
    }
    .help {
      margin: 0;
      font-size: var(--eb-fs-sm);
    }
    .options {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
      gap: var(--eb-space-3);
    }
  `,
})
export class ModifierDialogComponent {
  protected readonly ref = inject<DialogRef<ModifierDialogResult>>(DialogRef);
  protected readonly data = inject<ModifierDialogData>(DIALOG_DATA);
  protected readonly groups = MODIFIER_GROUPS;
  protected readonly help = HELP;
  protected readonly minPeriods = MIN_PERIODS;
  protected readonly maxPeriods = MAX_PERIODS;

  protected readonly type = signal<ModifierType | null>(this.data.modifier?.type ?? null);
  protected readonly within = signal(this.data.modifier?.partitionBy?.[0] ?? '');
  protected readonly along = signal(this.data.modifier?.along ?? '');
  protected readonly direction = signal<SortDirection>(this.data.modifier?.direction ?? 'DESC');
  protected readonly periods = signal(this.data.modifier?.periods ?? DEFAULT_PERIODS);
  protected readonly periodsOk = computed(() => this.type() !== 'MOVING_AVERAGE' || (Number.isInteger(this.periods()) && this.periods() >= MIN_PERIODS && this.periods() <= MAX_PERIODS));
  /** Period comparisons run along a date. */
  protected readonly alongChoices = computed(() => {
    const t = this.type();
    return t && (t.startsWith('PREVIOUS_PERIOD') || t.startsWith('LAST_YEAR')) ? this.data.dimensions.filter((d) => this.data.dateDimensions.includes(d.value)) : this.data.dimensions;
  });

  protected label(t: ModifierType): string {
    return modifierShortLabel(t);
  }

  protected partitioned(t: ModifierType): boolean {
    return isPartitioned(t);
  }

  protected ranking(t: ModifierType): boolean {
    return isRanking(t);
  }

  protected percent(t: ModifierType): boolean {
    return isPercentResult(t);
  }

  protected unavailable(t: ModifierType): string | null {
    return modifierUnavailable(t, { numeric: this.data.numeric, dimensions: this.data.dimensions.length, dateDimensions: this.data.dateDimensions.length });
  }

  /** The modifier as chosen (null = no calculation). */
  result(): MeasureModifier | null {
    const t = this.type();
    if (!t) return null;
    return cleanModifier({
      type: t,
      partitionBy: this.within() ? [this.within()] : [],
      along: this.along() || null,
      direction: this.direction(),
      periods: this.periods(),
    });
  }

  submit(): void {
    if (!this.periodsOk()) return;
    this.ref.close({ modifier: this.result() });
  }
}
