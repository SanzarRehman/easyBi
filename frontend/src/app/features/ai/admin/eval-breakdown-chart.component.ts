import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { EvalMetrics } from '@core/api/ai-admin-models';
import { ThemeService } from '@core/theme/theme.service';
import { echartsTheme } from '@shared/charts/chart-theme';
import type { EChartsOption } from 'echarts';
import { NgxEchartsDirective } from 'ngx-echarts';
import { pct } from './ai-admin-meta';

/** The scores drawn per group (in this order, one series each). */
export const BREAKDOWN_SERIES: readonly { key: keyof EvalMetrics; label: string }[] = [
  { key: 'meanDefinitionScore', label: 'Definition score' },
  { key: 'meanTableRecall', label: 'Tables in the answer' },
  { key: 'exactMatchRate', label: 'Exact match' },
];

export interface BreakdownRow {
  group: string;
  metrics: EvalMetrics;
}

/** Rows of a `byDifficulty` / `byCategory` map: difficulties in EASY, MEDIUM, HARD order, categories by size. */
export function breakdownRows(map: Record<string, EvalMetrics> | null | undefined, kind: 'difficulty' | 'category'): BreakdownRow[] {
  const order = ['EASY', 'MEDIUM', 'HARD'];
  const rows = Object.entries(map ?? {}).map(([group, metrics]) => ({ group, metrics }));
  if (kind === 'difficulty') {
    const rank = (g: string) => (order.includes(g) ? order.indexOf(g) : order.length);
    return rows.sort((a, b) => rank(a.group) - rank(b.group) || a.group.localeCompare(b.group));
  }
  return rows.sort((a, b) => b.metrics.questions - a.metrics.questions || a.group.localeCompare(b.group));
}

/** Grouped horizontal bars: one group per difficulty or category, one bar per score (0–100%). */
export function breakdownOption(rows: readonly BreakdownRow[]): EChartsOption {
  const groups = rows.map((r) => `${r.group} (${r.metrics.questions})`);
  return {
    grid: { left: 8, right: 24, top: 32, bottom: 8, containLabel: true },
    legend: { top: 0 },
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' }, valueFormatter: (v) => pct(typeof v === 'number' ? v / 100 : null) },
    xAxis: { type: 'value', min: 0, max: 100, axisLabel: { formatter: '{value}%' } },
    yAxis: { type: 'category', data: groups, inverse: true },
    series: BREAKDOWN_SERIES.map((s) => ({
      type: 'bar',
      name: s.label,
      barMaxWidth: 14,
      itemStyle: { borderRadius: [0, 4, 4, 0] },
      data: rows.map((r) => {
        const v = r.metrics[s.key];
        return typeof v === 'number' ? Math.round(v * 1000) / 10 : null;
      }),
    })),
  };
}

/** Scores of a run per difficulty or per category as grouped bars (ECharts loads lazily). A table follows for screen readers. */
@Component({
  selector: 'eb-eval-breakdown-chart',
  imports: [NgxEchartsDirective],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="chart" echarts [options]="option()" [theme]="theme()" [autoResize]="true" [style.height.px]="height()" role="img" [attr.aria-label]="label()"></div>`,
  styles: `
    :host {
      display: block;
    }
    .chart {
      width: 100%;
    }
  `,
})
export class EvalBreakdownChartComponent {
  private readonly themeService = inject(ThemeService);
  readonly rows = input.required<BreakdownRow[]>();
  readonly label = input('Scores');

  protected readonly theme = computed(() => {
    this.themeService.theme();
    return echartsTheme();
  });
  protected readonly option = computed(() => {
    this.themeService.theme();
    return breakdownOption(this.rows());
  });
  protected readonly height = computed(() => Math.max(140, 48 + this.rows().length * 52));
}
