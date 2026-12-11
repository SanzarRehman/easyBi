import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { QueryResult, VisualSpec } from '@core/api/models';
import { ThemeService } from '@core/theme/theme.service';
import { NgxEchartsDirective } from 'ngx-echarts';
import { IconComponent } from '../components/icon/icon.component';
import { SkeletonComponent } from '../components/states/skeleton.component';
import { buildChartOption, kpiModel, tableModel } from './chart-options';
import { chartPalette, echartsTheme } from './chart-theme';
import { VISUAL_LABELS, normalizeOptions } from './visual-options';

/**
 * Renders any report visual from `{visual, result}`: ECharts for charts (lazy-loaded), HTML for TABLE and KPI.
 * Handles loading, "no rows for you" (row security), empty results, theme switches (re-themes from the tokens)
 * and container resizes. Security banners and warnings are the caller's job; this only marks masked values.
 */
@Component({
  selector: 'eb-chart',
  imports: [NgxEchartsDirective, IconComponent, SkeletonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (!result()) {
      @if (loading()) {
        <div class="state"><eb-skeleton [rows]="4" /></div>
      } @else {
        <div class="state eb-muted">{{ placeholder() }}</div>
      }
    } @else if (result()!.appliedSecurity.noRows) {
      <div class="state" role="status" data-test="chart-no-rows">
        <eb-icon name="lock" [size]="18" />
        <span>{{ result()!.appliedSecurity.noRowsReason || 'Access rules hide every row of this data from you.' }}</span>
      </div>
    } @else if (!result()!.rows.length) {
      <div class="state eb-muted" role="status" data-test="chart-empty">
        <eb-icon name="filter" [size]="18" />
        <span>No data for these filters.</span>
      </div>
    } @else {
      @switch (type()) {
        @case ('KPI') {
          @if (kpi(); as k) {
            <div class="kpi" [class.is-refreshing]="loading()" role="figure" [attr.aria-label]="k.label + ': ' + k.value">
              <span class="kpi__value eb-num">{{ k.value }}</span>
              <span class="kpi__label">
                @if (k.masked) {
                  <eb-icon name="mask" [size]="12" label="Masked" />
                }
                {{ k.label }}
              </span>
            </div>
          }
        }
        @case ('TABLE') {
          @if (table(); as t) {
            <div class="table-wrap" [class.is-refreshing]="loading()" tabindex="0" [attr.aria-label]="ariaLabel()">
              <table class="eb-table eb-table--compact">
                <caption class="eb-visually-hidden">{{ ariaLabel() }}</caption>
                <thead>
                  <tr>
                    @for (c of t.columns; track c.name) {
                      <th scope="col" [class.is-num]="c.numeric" [class.masked]="c.masked">
                        @if (c.masked) {
                          <eb-icon name="mask" [size]="12" label="Masked" />
                        }
                        {{ c.label }}
                      </th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (row of t.rows; track $index) {
                    <tr>
                      @for (cell of row; track $index; let i = $index) {
                        <td [class.is-num]="t.columns[i].numeric" [class.masked]="t.columns[i].masked">{{ cell }}</td>
                      }
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        }
        @default {
          <div
            class="chart"
            [class.is-refreshing]="loading()"
            echarts
            [options]="chartOption()"
            [theme]="theme()"
            [autoResize]="true"
            role="img"
            [attr.aria-label]="ariaLabel()"
          ></div>
        }
      }
      @if (maskedCount()) {
        <span class="masked-note eb-badge eb-badge--masked" [title]="maskedCount() + ' masked field(s): values are hidden or partly replaced'">
          <eb-icon name="mask" [size]="11" /> Masked
        </span>
      }
    }
  `,
  styles: `
    :host {
      display: block;
      position: relative;
      height: 100%;
      min-height: 120px;
    }
    .state {
      display: flex;
      align-items: center;
      justify-content: center;
      gap: var(--eb-space-2);
      height: 100%;
      padding: var(--eb-space-4);
      text-align: center;
      color: var(--eb-text-2);
    }
    .chart {
      width: 100%;
      height: 100%;
      min-height: 120px;
    }
    .is-refreshing {
      opacity: 0.6;
      transition: opacity var(--eb-duration);
    }
    .kpi {
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: var(--eb-space-1);
      height: 100%;
      text-align: center;
    }
    .kpi__value {
      font-size: clamp(var(--eb-fs-2xl), 6cqi, 56px);
      font-weight: var(--eb-fw-semibold);
      line-height: var(--eb-lh-tight);
      color: var(--eb-text);
    }
    .kpi__label {
      display: inline-flex;
      align-items: center;
      gap: var(--eb-space-1);
      color: var(--eb-text-2);
    }
    :host {
      container-type: inline-size;
    }
    .table-wrap {
      height: 100%;
      overflow: auto;
      thead th {
        position: sticky;
        top: 0;
        z-index: 1;
      }
      th.masked,
      td.masked {
        color: var(--eb-masked);
      }
    }
    .masked-note {
      position: absolute;
      top: 0;
      right: 0;
    }
  `,
})
export class ChartComponent {
  private readonly themeService = inject(ThemeService);

  readonly visual = input.required<Pick<VisualSpec, 'type' | 'options'>>();
  readonly result = input<QueryResult | null>(null);
  readonly loading = input(false);
  readonly placeholder = input('Add fields to see the visual.');

  protected readonly type = computed(() => this.visual().type);
  protected readonly options = computed(() => normalizeOptions(this.visual().options));
  /** Re-read the tokens on theme switch. */
  protected readonly theme = computed(() => {
    this.themeService.theme();
    return echartsTheme();
  });
  private readonly palette = computed(() => {
    this.themeService.theme();
    return chartPalette();
  });
  protected readonly chartOption = computed(() => {
    const result = this.result();
    if (!result) return {};
    return buildChartOption({ type: this.type(), options: this.options(), result, palette: this.palette() }) ?? {};
  });
  protected readonly kpi = computed(() => {
    const result = this.result();
    return result ? kpiModel(result, this.options()) : null;
  });
  protected readonly table = computed(() => {
    const result = this.result();
    return result ? tableModel(result, this.options()) : null;
  });
  protected readonly maskedCount = computed(() => this.result()?.columns.filter((c) => c.masked).length ?? 0);
  protected readonly ariaLabel = computed(() => {
    const result = this.result();
    const title = this.options().title.text;
    const kind = VISUAL_LABELS[this.type()];
    const cols = result?.columns.map((c) => c.label).join(', ') ?? '';
    return `${title ? title + ' — ' : ''}${kind} of ${cols}${result ? `, ${result.rows.length} rows` : ''}`;
  });
}
