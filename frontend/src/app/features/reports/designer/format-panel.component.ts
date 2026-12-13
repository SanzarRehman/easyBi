import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { VisualType } from '@core/api/models';
import { ConditionalFormatting } from '@shared/charts/conditional-format';
import { LegendPosition, MatrixSettings, NumberStyle, VisualOptions, matrixSettings, tableSettings } from '@shared/charts/visual-options';
import { AnalyticsPanelComponent } from './analytics-panel.component';
import { CfMeasureChoice, ConditionalFormatPanelComponent } from './conditional-format-panel.component';
import { VisualTypeSettingsComponent } from './visual-type-settings.component';

const CARTESIAN: readonly VisualType[] = ['BAR', 'COLUMN', 'STACKED_BAR', 'LINE', 'AREA', 'COMBO', 'SCATTER', 'WATERFALL', 'HEATMAP'];
const LINES: readonly VisualType[] = ['LINE', 'AREA', 'COMBO'];
const NO_LEGEND: readonly VisualType[] = ['TABLE', 'KPI', 'MATRIX', 'GAUGE', 'FUNNEL', 'TREEMAP', 'HEATMAP', 'MAP'];
/** Visuals without data labels (HTML visuals and the gauge, which always shows its value). */
const NO_LABELS: readonly VisualType[] = ['TABLE', 'KPI', 'MATRIX', 'GAUGE'];
const FORMATTED: readonly VisualType[] = ['TABLE', 'MATRIX', 'KPI'];

/**
 * Format tab of the designer: title, legend, data labels, number format, axes, line smoothing, series colours, the
 * matrix and table totals, conditional formatting (TABLE, MATRIX, KPI), the gauge / funnel / waterfall / map
 * settings, and analytics (reference lines, trend line, forecast).
 */
@Component({
  selector: 'eb-format-panel',
  imports: [ConditionalFormatPanelComponent, VisualTypeSettingsComponent, AnalyticsPanelComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="fp">
    <fieldset>
      <legend>Title</legend>
      <label class="eb-check"><input type="checkbox" [checked]="options().title.show" (change)="part('title', { show: $any($event.target).checked })" /> Show title</label>
      <div class="eb-field">
        <label for="fp-title">Title text</label>
        <input id="fp-title" class="eb-input eb-input--sm" [value]="options().title.text ?? ''" placeholder="The report name" (change)="part('title', { text: $any($event.target).value || null })" />
      </div>
    </fieldset>

    @if (hasLegend() || hasLabels()) {
      <fieldset>
        <legend>{{ hasLegend() ? 'Legend and labels' : 'Labels' }}</legend>
        @if (hasLegend()) {
          <label class="eb-check"><input type="checkbox" [checked]="options().legend.show" (change)="part('legend', { show: $any($event.target).checked })" /> Show legend</label>
          <div class="eb-field">
            <label for="fp-legend">Legend position</label>
            <select id="fp-legend" class="eb-select eb-input--sm" [value]="options().legend.position" (change)="setLegend($any($event.target).value)">
              <option value="bottom">Bottom</option>
              <option value="top">Top</option>
              <option value="right">Right</option>
            </select>
          </div>
        }
        <label class="eb-check"><input type="checkbox" [checked]="options().dataLabels" (change)="patch({ dataLabels: $any($event.target).checked })" /> Data labels</label>
      </fieldset>
    }

    <fieldset>
      <legend>Numbers</legend>
      <div class="eb-field">
        <label for="fp-style">Number format</label>
        <select id="fp-style" class="eb-select eb-input--sm" [value]="options().numberFormat.style" (change)="setStyle($any($event.target).value)">
          <option value="auto">Automatic (from the field)</option>
          <option value="number">Number</option>
          <option value="compact">Compact (1.2K, 3.4M)</option>
          <option value="percent">Percent (0.25 → 25%)</option>
          <option value="currency">Currency</option>
        </select>
      </div>
      <div class="pair">
        <div class="eb-field">
          <label for="fp-decimals">Decimals</label>
          <select id="fp-decimals" class="eb-select eb-input--sm" [value]="options().numberFormat.decimals ?? ''" (change)="setDecimals($any($event.target).value)">
            <option value="">Auto</option>
            @for (d of decimals; track d) {
              <option [value]="d" [selected]="d === options().numberFormat.decimals">{{ d }}</option>
            }
          </select>
        </div>
        @if (options().numberFormat.style === 'currency') {
          <div class="eb-field">
            <label for="fp-currency">Currency</label>
            <select id="fp-currency" class="eb-select eb-input--sm" [value]="options().numberFormat.currency" (change)="part('numberFormat', { currency: $any($event.target).value })">
              @for (c of currencies; track c) {
                <option [value]="c" [selected]="c === options().numberFormat.currency">{{ c }}</option>
              }
            </select>
          </div>
        }
      </div>
    </fieldset>

    @if (type() === 'MATRIX') {
      <fieldset data-test="matrix-format">
        <legend>Totals</legend>
        <label class="eb-check"><input type="checkbox" [checked]="matrix().rowSubtotals" (change)="setMatrix({ rowSubtotals: $any($event.target).checked })" /> Row subtotals</label>
        <label class="eb-check"><input type="checkbox" [checked]="matrix().columnTotals" (change)="setMatrix({ columnTotals: $any($event.target).checked })" /> Column totals</label>
        <label class="eb-check"><input type="checkbox" [checked]="matrix().grandTotal" (change)="setMatrix({ grandTotal: $any($event.target).checked })" /> Grand total</label>
        <p class="hint">Totals are computed by the database for each level, so averages and distinct counts stay right.</p>
      </fieldset>
    }
    @if (type() === 'TABLE') {
      <fieldset data-test="table-format">
        <legend>Totals</legend>
        <label class="eb-check"><input type="checkbox" [checked]="tableTotals()" (change)="patch({ table: { totals: $any($event.target).checked } })" /> Total row</label>
      </fieldset>
    }
    <eb-visual-type-settings [type]="type()" [options]="options()" [palette]="palette()" (optionsChange)="optionsChange.emit($event)" />
    @if (formatted()) {
      <eb-cf-panel [type]="type()" [value]="options().conditionalFormatting ?? null" [measures]="measures()" [palette]="palette()" (valueChange)="setCf($event)" />
    }

    @if (cartesian()) {
      <fieldset>
        <legend>Axes</legend>
        <div class="eb-field">
          <label for="fp-x">X axis title</label>
          <input id="fp-x" class="eb-input eb-input--sm" [value]="options().axis.xTitle ?? ''" (change)="part('axis', { xTitle: $any($event.target).value || null })" />
        </div>
        <div class="eb-field">
          <label for="fp-y">Y axis title</label>
          <input id="fp-y" class="eb-input eb-input--sm" [value]="options().axis.yTitle ?? ''" (change)="part('axis', { yTitle: $any($event.target).value || null })" />
        </div>
        <label class="eb-check"><input type="checkbox" [checked]="options().axis.gridLines" (change)="part('axis', { gridLines: $any($event.target).checked })" /> Grid lines</label>
        @if (lines()) {
          <label class="eb-check"><input type="checkbox" [checked]="options().smooth" (change)="patch({ smooth: $any($event.target).checked })" /> Smooth lines</label>
        }
      </fieldset>
    }

    <eb-analytics-panel [type]="type()" [options]="options()" [measures]="measures()" [series]="series()" [palette]="palette()" (optionsChange)="optionsChange.emit($event)" />

    @if (series().length) {
      <fieldset>
        <legend>Colours</legend>
        @for (s of series(); track s.key; let si = $index) {
          <div class="series" role="radiogroup" [attr.aria-label]="'Colour of ' + s.name">
            <span class="eb-truncate series__name" [title]="s.name">{{ s.name }}</span>
            @for (c of palette(); track $index; let i = $index) {
              <button
                type="button"
                role="radio"
                class="swatch"
                [style.background]="c"
                [attr.aria-checked]="colourOf(s.key, si) === i"
                [attr.aria-label]="'Colour ' + (i + 1)"
                (click)="setColour(s.key, i)"
              ></button>
            }
          </div>
        }
        <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="patch({ seriesColors: {} })">Reset colours</button>
      </fieldset>
    }
  </div>`,
  styles: `
    .fp {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-3);
    }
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
    .series {
      display: flex;
      align-items: center;
      gap: var(--eb-space-1);
    }
    .series__name {
      flex: 1;
      min-width: 0;
      font-size: var(--eb-fs-sm);
    }
    .swatch {
      width: 16px;
      height: 16px;
      padding: 0;
      border: 1px solid var(--eb-border-strong);
      border-radius: var(--eb-radius-sm);
      cursor: pointer;
      &[aria-checked='true'] {
        box-shadow: var(--eb-focus-ring);
      }
    }
  `,
})
export class FormatPanelComponent {
  readonly type = input.required<VisualType>();
  readonly options = input.required<VisualOptions>();
  readonly series = input<readonly { key: string; name: string }[]>([]);
  readonly palette = input<readonly string[]>([]);
  /** The measure columns conditional formatting can use. */
  readonly measures = input<readonly CfMeasureChoice[]>([]);
  readonly optionsChange = output<VisualOptions>();

  protected readonly decimals = [0, 1, 2, 3, 4];
  protected readonly currencies = ['USD', 'EUR', 'GBP', 'KZT', 'RUB', 'CNY', 'JPY', 'INR', 'AED'];
  protected readonly cartesian = computed(() => CARTESIAN.includes(this.type()));
  protected readonly lines = computed(() => LINES.includes(this.type()));
  protected readonly hasLegend = computed(() => !NO_LEGEND.includes(this.type()));
  protected readonly hasLabels = computed(() => !NO_LABELS.includes(this.type()));
  protected readonly formatted = computed(() => FORMATTED.includes(this.type()));
  protected readonly matrix = computed(() => matrixSettings(this.options()));
  protected readonly tableTotals = computed(() => tableSettings(this.options()).totals);

  patch(patch: Partial<VisualOptions>): void {
    this.optionsChange.emit({ ...this.options(), ...patch });
  }

  /** Changes some properties of one option group (title, legend, numberFormat, axis). */
  part<K extends 'title' | 'legend' | 'numberFormat' | 'axis'>(key: K, value: Partial<VisualOptions[K]>): void {
    this.patch({ [key]: { ...this.options()[key], ...value } } as Partial<VisualOptions>);
  }

  setMatrix(patch: Partial<MatrixSettings>): void {
    this.patch({ matrix: { ...this.matrix(), ...patch } });
  }

  /** Stores conditional formatting; none at all removes the key, so the saved options stay as before. */
  setCf(cf: ConditionalFormatting | null): void {
    const next: VisualOptions = { ...this.options() };
    if (cf) next.conditionalFormatting = cf;
    else delete next.conditionalFormatting;
    this.optionsChange.emit(next);
  }

  setLegend(position: LegendPosition): void {
    this.patch({ legend: { ...this.options().legend, position } });
  }

  setStyle(style: NumberStyle): void {
    this.patch({ numberFormat: { ...this.options().numberFormat, style } });
  }

  setDecimals(value: string): void {
    this.patch({ numberFormat: { ...this.options().numberFormat, decimals: value === '' ? null : Number(value) } });
  }

  protected colourOf(key: string, index: number): number {
    const len = this.palette().length || 8;
    return (this.options().seriesColors[key] ?? index) % len;
  }

  setColour(key: string, index: number): void {
    this.patch({ seriesColors: { ...this.options().seriesColors, [key]: index } });
  }
}
