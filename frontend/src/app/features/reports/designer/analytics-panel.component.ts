import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { VisualType } from '@core/api/models';
import {
  DYNAMIC_KINDS,
  ForecastSettings,
  MAX_HORIZON,
  MAX_REFERENCE_LINES,
  REFERENCE_KINDS,
  REFERENCE_LINES_VERSION,
  ReferenceKind,
  ReferenceLine,
  defaultForecast,
  newReferenceLine,
} from '@shared/charts/analytics-options';
import { FORECAST_VISUALS, TREND_VISUALS } from '@shared/charts/chart-analytics';
import { REFERENCE_LINE_VISUALS } from '@shared/charts/reference-lines';
import { VisualOptions } from '@shared/charts/visual-options';
import { IconComponent } from '@shared/components/icon/icon.component';
import { CfColorComponent } from './cf-color.component';
import { CfMeasureChoice } from './conditional-format-panel.component';

/**
 * Analytics in the designer's Format tab: reference lines and target bands (cartesian charts), a trend line and a
 * forecast (line and area charts over a date with a time grain). Every change is emitted at once for a live preview.
 */
@Component({
  selector: 'eb-analytics-panel',
  imports: [CfColorComponent, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (hasLines()) {
      <fieldset data-test="reference-lines">
        <legend>Reference lines</legend>
        @for (line of lines(); track $index; let i = $index) {
          <div class="item" [attr.data-test]="'ref-line-' + i">
            <div class="item__head">
              <label class="eb-visually-hidden" [for]="'ref-kind-' + i">Kind of line {{ i + 1 }}</label>
              <select class="eb-select eb-input--sm" [id]="'ref-kind-' + i" (change)="setKind(i, $any($event.target).value)">
                @for (k of kinds; track k.value) {
                  <option [value]="k.value" [selected]="k.value === line.kind">{{ k.label }}</option>
                }
              </select>
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [attr.aria-label]="'Remove line ' + (i + 1)" (click)="remove(i)">
                <eb-icon name="x" [size]="14" />
              </button>
            </div>
            @switch (line.kind) {
              @case ('constant') {
                <div class="eb-field">
                  <label [for]="'ref-value-' + i">Value</label>
                  <input class="eb-input eb-input--sm" type="number" [id]="'ref-value-' + i" [value]="line.value ?? ''" (change)="update(i, { value: number($any($event.target).value) })" />
                </div>
              }
              @case ('band') {
                <div class="pair">
                  <div class="eb-field">
                    <label [for]="'ref-from-' + i">From</label>
                    <input class="eb-input eb-input--sm" type="number" [id]="'ref-from-' + i" [value]="line.from ?? ''" (change)="update(i, { from: number($any($event.target).value) })" />
                  </div>
                  <div class="eb-field">
                    <label [for]="'ref-to-' + i">To</label>
                    <input class="eb-input eb-input--sm" type="number" [id]="'ref-to-' + i" [value]="line.to ?? ''" (change)="update(i, { to: number($any($event.target).value) })" />
                  </div>
                </div>
              }
              @default {
                @if (line.kind === 'percentile') {
                  <div class="eb-field">
                    <label [for]="'ref-pct-' + i">Percentile (1–99)</label>
                    <input class="eb-input eb-input--sm" type="number" min="1" max="99" [id]="'ref-pct-' + i" [value]="line.percentile ?? 90" (change)="setPercentile(i, $any($event.target).value)" />
                  </div>
                }
                <div class="eb-field">
                  <label [for]="'ref-measure-' + i">Of</label>
                  <select class="eb-select eb-input--sm" [id]="'ref-measure-' + i" (change)="update(i, { measure: $any($event.target).value || null })">
                    <option value="" [selected]="!line.measure">{{ type() === 'SCATTER' ? 'The Y measure' : 'The first measure' }}</option>
                    @for (m of measures(); track m.value) {
                      <option [value]="m.value" [selected]="m.value === line.measure">{{ m.label }}</option>
                    }
                  </select>
                </div>
              }
            }
            @if (type() === 'SCATTER' && !isDynamic(line.kind)) {
              <div class="eb-field">
                <label [for]="'ref-axis-' + i">Axis</label>
                <select class="eb-select eb-input--sm" [id]="'ref-axis-' + i" (change)="update(i, { axis: $any($event.target).value === 'x' ? 'x' : 'value' })">
                  <option value="value" [selected]="line.axis !== 'x'">Y (horizontal line)</option>
                  <option value="x" [selected]="line.axis === 'x'">X (vertical line)</option>
                </select>
              </div>
            }
            <div class="eb-field">
              <label [for]="'ref-label-' + i">Label</label>
              <input class="eb-input eb-input--sm" [id]="'ref-label-' + i" [value]="line.label ?? ''" placeholder="Automatic" (change)="update(i, { label: $any($event.target).value.trim() || null })" />
            </div>
            @if (line.kind !== 'band') {
              <div class="eb-field">
                <label [for]="'ref-style-' + i">Line</label>
                <select class="eb-select eb-input--sm" [id]="'ref-style-' + i" (change)="update(i, { style: $any($event.target).value })">
                  <option value="dashed" [selected]="line.style === 'dashed'">Dashed</option>
                  <option value="solid" [selected]="line.style === 'solid'">Solid</option>
                  <option value="dotted" [selected]="line.style === 'dotted'">Dotted</option>
                </select>
              </div>
            }
            <eb-cf-color [label]="'Colour of line ' + (i + 1)" [allowNone]="true" [value]="line.color" [palette]="palette()" (valueChange)="update(i, { color: $event })" />
          </div>
        }
        @if (lines().length < maxLines) {
          <label class="eb-visually-hidden" for="ref-add">Add a reference line</label>
          <select id="ref-add" class="eb-select eb-input--sm" (change)="add($any($event.target).value); $any($event.target).value = ''" data-test="ref-add">
            <option value="" selected>Add a line…</option>
            @for (k of kinds; track k.value) {
              <option [value]="k.value">{{ k.label }}</option>
            }
          </select>
        }
      </fieldset>
    }

    @if (hasTrend() || hasForecast()) {
      <fieldset data-test="trend-forecast">
        <legend>Trend and forecast</legend>
        @if (hasTrend()) {
          <label class="eb-check"><input type="checkbox" [checked]="!!options().trendLine?.show" (change)="setTrend($any($event.target).checked)" data-test="trend-toggle" /> Trend line</label>
        }
        @if (hasForecast()) {
          <label class="eb-check">
            <input type="checkbox" [checked]="!!forecast()?.show" [disabled]="!dateAxis()" (change)="setForecastOn($any($event.target).checked)" data-test="forecast-toggle" /> Forecast
          </label>
          @if (!dateAxis()) {
            <p class="hint">A forecast needs a date grouped by day, week, month, quarter or year on the axis.</p>
          }
          @if (forecast(); as f) {
            <div class="pair">
              <div class="eb-field">
                <label for="fc-horizon">Periods ahead</label>
                <input id="fc-horizon" class="eb-input eb-input--sm" type="number" min="1" [max]="maxHorizon" [value]="f.horizon" (change)="setHorizon($any($event.target).value)" />
              </div>
              <div class="eb-field">
                <label for="fc-confidence">Interval</label>
                <select id="fc-confidence" class="eb-select eb-input--sm" (change)="setForecast({ confidence: $any($event.target).value === '80' ? 80 : 95 })">
                  <option value="95" [selected]="f.confidence === 95">95%</option>
                  <option value="80" [selected]="f.confidence === 80">80%</option>
                </select>
              </div>
            </div>
            <div class="pair">
              <div class="eb-field">
                <label for="fc-season">Seasonality</label>
                <select id="fc-season" class="eb-select eb-input--sm" (change)="setSeasonality($any($event.target).value)">
                  <option value="auto" [selected]="f.seasonality === 'auto'">Automatic</option>
                  <option value="none" [selected]="f.seasonality === 'none'">None</option>
                  <option value="period" [selected]="f.seasonality === 'period'">Every N periods</option>
                </select>
              </div>
              @if (f.seasonality === 'period') {
                <div class="eb-field">
                  <label for="fc-period">N</label>
                  <input id="fc-period" class="eb-input eb-input--sm" type="number" min="2" [value]="f.period ?? 12" (change)="setPeriod($any($event.target).value)" />
                </div>
              }
            </div>
            @if (series().length > 1) {
              <div class="eb-field">
                <label for="fc-series">Series</label>
                <select id="fc-series" class="eb-select eb-input--sm" (change)="setForecast({ series: $any($event.target).value || null })">
                  <option value="" [selected]="!f.series">The first series</option>
                  @for (s of series(); track s.key) {
                    <option [value]="s.key" [selected]="s.key === f.series">{{ s.name }}</option>
                  }
                </select>
              </div>
            }
            <p class="hint">Holt-Winters exponential smoothing with a shaded prediction interval.</p>
          }
        }
      </fieldset>
    }
  `,
  styles: `
    fieldset {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
      margin: 0;
      padding: 0 0 var(--eb-space-3);
      border: 0;
      border-bottom: 1px solid var(--eb-border-subtle);
    }
    legend {
      padding: 0;
      margin-bottom: var(--eb-space-2);
      font-weight: var(--eb-fw-semibold);
      font-size: var(--eb-fs-sm);
      color: var(--eb-text-2);
    }
    .item {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
      padding: var(--eb-space-2);
      border: 1px solid var(--eb-border-subtle);
      border-radius: var(--eb-radius-md);
    }
    .item__head {
      display: flex;
      align-items: center;
      gap: var(--eb-space-1);
      select {
        flex: 1;
      }
    }
    .pair {
      display: flex;
      gap: var(--eb-space-2);
      > * {
        flex: 1;
      }
    }
    .hint {
      margin: 0;
      font-size: var(--eb-fs-xs);
      color: var(--eb-text-3);
    }
  `,
})
export class AnalyticsPanelComponent {
  readonly type = input.required<VisualType>();
  readonly options = input.required<VisualOptions>();
  /** The measure columns (result column name and label) dynamic lines can use. */
  readonly measures = input<readonly CfMeasureChoice[]>([]);
  readonly series = input<readonly { key: string; name: string }[]>([]);
  readonly palette = input<readonly string[]>([]);
  readonly optionsChange = output<VisualOptions>();

  protected readonly kinds = REFERENCE_KINDS;
  protected readonly maxLines = MAX_REFERENCE_LINES;
  protected readonly maxHorizon = MAX_HORIZON;
  protected readonly hasLines = computed(() => REFERENCE_LINE_VISUALS.includes(this.type()));
  protected readonly hasTrend = computed(() => TREND_VISUALS.includes(this.type()));
  protected readonly hasForecast = computed(() => FORECAST_VISUALS.includes(this.type()));
  protected readonly lines = computed(() => this.options().referenceLines?.lines ?? []);
  protected readonly forecast = computed(() => this.options().forecast ?? null);
  /** The axis is a date with a time grain (what a forecast needs). */
  protected readonly dateAxis = computed(() => !!this.options().wells.category[0]?.timeGrain);

  protected isDynamic(kind: ReferenceKind): boolean {
    return DYNAMIC_KINDS.includes(kind);
  }

  /** A number from an input, or null when blank or not a number. */
  protected number(text: string): number | null {
    if (text === null || text === undefined || String(text).trim() === '') return null;
    const n = Number(text);
    return Number.isFinite(n) ? n : null;
  }

  private emit(patch: Partial<VisualOptions>, remove: (keyof VisualOptions)[] = []): void {
    const next: VisualOptions = { ...this.options(), ...patch };
    for (const key of remove) delete next[key];
    this.optionsChange.emit(next);
  }

  /** Stores the lines; none at all removes the key, so the saved options stay as before. */
  private setLines(lines: ReferenceLine[]): void {
    if (lines.length) this.emit({ referenceLines: { v: REFERENCE_LINES_VERSION, lines } });
    else this.emit({}, ['referenceLines']);
  }

  add(kind: string): void {
    const known = REFERENCE_KINDS.find((k) => k.value === kind);
    if (!known || this.lines().length >= MAX_REFERENCE_LINES) return;
    this.setLines([...this.lines(), newReferenceLine(known.value)]);
  }

  remove(index: number): void {
    this.setLines(this.lines().filter((_, i) => i !== index));
  }

  update(index: number, patch: Partial<ReferenceLine>): void {
    this.setLines(this.lines().map((l, i) => (i === index ? { ...l, ...patch } : l)));
  }

  /** A new kind keeps the label, colour and measure; the values start as for a new line of that kind. */
  setKind(index: number, kind: string): void {
    const known = REFERENCE_KINDS.find((k) => k.value === kind);
    const old = this.lines()[index];
    if (!known || !old) return;
    const fresh = newReferenceLine(known.value);
    this.setLines(this.lines().map((l, i) => (i === index ? { ...fresh, label: old.label, color: old.color, measure: old.measure, axis: old.axis } : l)));
  }

  setPercentile(index: number, text: string): void {
    const n = this.number(text);
    this.update(index, { percentile: n === null ? 90 : Math.min(99, Math.max(1, Math.round(n))) });
  }

  setTrend(on: boolean): void {
    if (on) this.emit({ trendLine: { show: true } });
    else this.emit({}, ['trendLine']);
  }

  setForecastOn(on: boolean): void {
    if (on) this.emit({ forecast: { ...defaultForecast(), ...(this.forecast() ?? {}), show: true } });
    else this.emit({}, ['forecast']);
  }

  setForecast(patch: Partial<ForecastSettings>): void {
    const f = this.forecast();
    if (f) this.emit({ forecast: { ...f, ...patch } });
  }

  setHorizon(text: string): void {
    const n = this.number(text);
    this.setForecast({ horizon: n === null ? 6 : Math.min(MAX_HORIZON, Math.max(1, Math.round(n))) });
  }

  setSeasonality(value: string): void {
    const seasonality = value === 'none' || value === 'period' ? value : 'auto';
    this.setForecast({ seasonality, period: seasonality === 'period' ? (this.forecast()?.period ?? 12) : this.forecast()?.period ?? null });
  }

  setPeriod(text: string): void {
    const n = this.number(text);
    this.setForecast({ period: n === null ? null : Math.min(366, Math.max(2, Math.round(n))) });
  }
}
