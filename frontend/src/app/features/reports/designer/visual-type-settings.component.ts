import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { VisualType } from '@core/api/models';
import { CF_AMBER, CF_GREEN, CF_RED } from '@shared/charts/conditional-format';
import { VisualOptions } from '@shared/charts/visual-options';
import {
  GaugeBand,
  GaugeSettings,
  MAX_GAUGE_BANDS,
  MapSettings,
  WaterfallSettings,
  funnelSettings,
  gaugeSettings,
  mapSettings,
  waterfallSettings,
} from '@shared/charts/visual-settings';
import { IconComponent } from '@shared/components/icon/icon.component';
import { CfColorComponent } from './cf-color.component';

const BAND_COLORS = [CF_RED, CF_AMBER, CF_GREEN];

/** Format settings of the gauge, funnel, waterfall and map visuals (options.gauge / funnel / waterfall / map). */
@Component({
  selector: 'eb-visual-type-settings',
  imports: [CfColorComponent, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (type()) {
      @case ('GAUGE') {
        <fieldset data-test="gauge-format">
          <legend>Gauge</legend>
          <div class="pair">
            <div class="eb-field">
              <label for="vt-gauge-min">Minimum</label>
              <input id="vt-gauge-min" class="eb-input eb-input--sm" type="number" placeholder="0" [value]="gauge().min ?? ''" (change)="setGauge({ min: number($any($event.target).value) })" />
            </div>
            <div class="eb-field">
              <label for="vt-gauge-max">Maximum</label>
              <input id="vt-gauge-max" class="eb-input eb-input--sm" type="number" placeholder="Automatic" [value]="gauge().max ?? ''" (change)="setGauge({ max: number($any($event.target).value) })" />
            </div>
          </div>
          <div class="eb-field">
            <label for="vt-gauge-target">Target</label>
            <input id="vt-gauge-target" class="eb-input eb-input--sm" type="number" placeholder="From a measure, or none" [value]="gauge().target ?? ''" (change)="setGauge({ target: number($any($event.target).value) })" />
          </div>
          <div class="eb-field">
            <label for="vt-gauge-second">Second value in the well</label>
            <select id="vt-gauge-second" class="eb-select eb-input--sm" [value]="gauge().secondMeasure" (change)="setGauge({ secondMeasure: $any($event.target).value === 'max' ? 'max' : 'target' })">
              <option value="target" [selected]="gauge().secondMeasure === 'target'">Target (third: maximum)</option>
              <option value="max" [selected]="gauge().secondMeasure === 'max'">Maximum (third: target)</option>
            </select>
          </div>
          <p class="hint">Empty boxes use the measures in the well; a number you type wins.</p>
          <span class="sub">Colour bands</span>
          @for (band of gauge().bands; track $index; let i = $index) {
            <div class="band" [attr.data-test]="'gauge-band-' + i">
              <label class="eb-visually-hidden" [for]="'vt-band-' + i">Band {{ i + 1 }} up to</label>
              <input [id]="'vt-band-' + i" class="eb-input eb-input--sm" type="number" [value]="band.to" (change)="setBand(i, { to: number($any($event.target).value) ?? band.to })" />
              <eb-cf-color [label]="'Band ' + (i + 1) + ' colour'" [value]="band.color" [palette]="palette()" (valueChange)="setBand(i, { color: $event ?? band.color })" />
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [attr.aria-label]="'Remove band ' + (i + 1)" (click)="removeBand(i)">
                <eb-icon name="x" [size]="14" />
              </button>
            </div>
          }
          @if (gauge().bands.length < maxBands) {
            <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="addBand()" data-test="gauge-add-band"><eb-icon name="plus" [size]="14" /> Add band</button>
          }
        </fieldset>
      }
      @case ('FUNNEL') {
        <fieldset data-test="funnel-format">
          <legend>Funnel</legend>
          <div class="eb-field">
            <label for="vt-funnel-sort">Stage order</label>
            <select id="vt-funnel-sort" class="eb-select eb-input--sm" [value]="funnel().sort" (change)="patch({ funnel: { sort: $any($event.target).value === 'none' ? 'none' : 'descending' } })">
              <option value="descending" [selected]="funnel().sort === 'descending'">Largest first</option>
              <option value="none" [selected]="funnel().sort === 'none'">As sorted in the query</option>
            </select>
          </div>
          <p class="hint">Each stage shows its share of the previous stage.</p>
        </fieldset>
      }
      @case ('WATERFALL') {
        <fieldset data-test="waterfall-format">
          <legend>Waterfall</legend>
          <label class="eb-check"><input type="checkbox" [checked]="waterfall().total" (change)="setWaterfall({ total: $any($event.target).checked })" /> Total bar</label>
          <span class="sub">Increase</span>
          <eb-cf-color label="Increase colour" [allowNone]="true" [value]="waterfall().increase" [palette]="palette()" (valueChange)="setWaterfall({ increase: $event })" />
          <span class="sub">Decrease</span>
          <eb-cf-color label="Decrease colour" [allowNone]="true" [value]="waterfall().decrease" [palette]="palette()" (valueChange)="setWaterfall({ decrease: $event })" />
          <span class="sub">Total</span>
          <eb-cf-color label="Total colour" [allowNone]="true" [value]="waterfall().totalColor" [palette]="palette()" (valueChange)="setWaterfall({ totalColor: $event })" />
          <p class="hint">No colour uses the theme's.</p>
        </fieldset>
      }
      @case ('MAP') {
        <fieldset data-test="map-format">
          <legend>Map</legend>
          <div class="eb-field">
            <label for="vt-map-kind">Map type</label>
            <select id="vt-map-kind" class="eb-select eb-input--sm" [value]="map().kind" (change)="setMap($any($event.target).value)">
              <option value="auto" [selected]="map().kind === 'auto'">Automatic</option>
              <option value="filled" [selected]="map().kind === 'filled'">Countries, coloured by value</option>
              <option value="points" [selected]="map().kind === 'points'">Points by latitude and longitude</option>
            </select>
          </div>
          <p class="hint">Countries match by English name or ISO code (US, USA). Points need latitude and longitude fields in Location.</p>
        </fieldset>
      }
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
    .pair {
      display: flex;
      gap: var(--eb-space-2);
      > * {
        flex: 1;
      }
    }
    .band {
      display: flex;
      align-items: center;
      gap: var(--eb-space-1);
      input {
        width: 88px;
        flex: none;
      }
    }
    .sub {
      font-size: var(--eb-fs-xs);
      color: var(--eb-text-2);
    }
    .hint {
      margin: 0;
      font-size: var(--eb-fs-xs);
      color: var(--eb-text-3);
    }
  `,
})
export class VisualTypeSettingsComponent {
  readonly type = input.required<VisualType>();
  readonly options = input.required<VisualOptions>();
  readonly palette = input<readonly string[]>([]);
  readonly optionsChange = output<VisualOptions>();

  protected readonly maxBands = MAX_GAUGE_BANDS;
  protected readonly gauge = computed(() => gaugeSettings(this.options()));
  protected readonly funnel = computed(() => funnelSettings(this.options()));
  protected readonly waterfall = computed(() => waterfallSettings(this.options()));
  protected readonly map = computed(() => mapSettings(this.options()));

  /** A number from an input, or null when blank or not a number. */
  protected number(text: string): number | null {
    if (text === null || text === undefined || String(text).trim() === '') return null;
    const n = Number(text);
    return Number.isFinite(n) ? n : null;
  }

  patch(patch: Partial<VisualOptions>): void {
    this.optionsChange.emit({ ...this.options(), ...patch });
  }

  setGauge(patch: Partial<GaugeSettings>): void {
    this.patch({ gauge: { ...this.gauge(), ...patch } });
  }

  addBand(): void {
    const bands = this.gauge().bands;
    const last = bands[bands.length - 1]?.to ?? 0;
    const color = BAND_COLORS[bands.length % BAND_COLORS.length];
    this.setGauge({ bands: [...bands, { to: last + (this.gauge().max ?? 100) / 3, color }] });
  }

  setBand(index: number, patch: Partial<GaugeBand>): void {
    const bands = this.gauge()
      .bands.map((b, i) => (i === index ? { ...b, ...patch } : b))
      .sort((a, b) => a.to - b.to);
    this.setGauge({ bands });
  }

  removeBand(index: number): void {
    this.setGauge({ bands: this.gauge().bands.filter((_, i) => i !== index) });
  }

  setWaterfall(patch: Partial<WaterfallSettings>): void {
    this.patch({ waterfall: { ...this.waterfall(), ...patch } });
  }

  setMap(kind: string): void {
    const next: MapSettings = { kind: kind === 'filled' || kind === 'points' ? kind : 'auto' };
    this.patch({ map: next });
  }
}
