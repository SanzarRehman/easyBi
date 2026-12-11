import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { LineageResult, Neighbourhood } from '@core/api/graph-models';
import { ThemeService } from '@core/theme/theme.service';
import { chartPalette, echartsTheme } from '@shared/charts/chart-theme';
import type { EChartsOption } from 'echarts';
import { NgxEchartsDirective } from 'ngx-echarts';
import { ChartColors, lineageOption, neighbourhoodOption } from './graph-chart';

function themeColors(): ChartColors {
  const style = getComputedStyle(document.documentElement);
  const read = (name: string) => style.getPropertyValue(name).trim();
  return { palette: chartPalette(), ink: read('--eb-chart-ink-2') || read('--eb-text-2'), accent: read('--eb-accent') };
}

/**
 * A node-link diagram (ECharts `graph` series, ECharts loads lazily). Give it a lineage result (layered) or a
 * neighbourhood (force layout). Emits the uid of a clicked node. The parent lists the same nodes as links for
 * keyboard and screen reader users.
 */
@Component({
  selector: 'eb-graph-canvas',
  imports: [NgxEchartsDirective],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div
    class="canvas"
    echarts
    [options]="option()"
    [theme]="theme()"
    [autoResize]="true"
    (chartClick)="onClick($event)"
    role="img"
    [attr.aria-label]="label()"
  ></div>`,
  styles: `
    :host {
      display: block;
    }
    .canvas {
      width: 100%;
      height: var(--graph-height, 420px);
    }
  `,
})
export class GraphCanvasComponent {
  private readonly themeService = inject(ThemeService);
  readonly lineage = input<LineageResult | null>(null);
  readonly neighbourhood = input<Neighbourhood | null>(null);
  readonly label = input('Graph');
  readonly nodeClick = output<string>();

  protected readonly theme = computed(() => {
    this.themeService.theme();
    return echartsTheme();
  });
  protected readonly option = computed<EChartsOption>(() => {
    this.themeService.theme();
    const colors = themeColors();
    const lineage = this.lineage();
    if (lineage) return lineageOption(lineage, colors);
    const hood = this.neighbourhood();
    return hood ? neighbourhoodOption(hood, colors) : {};
  });

  onClick(event: unknown): void {
    const e = event as { dataType?: string; data?: { id?: string } };
    if (e?.dataType === 'node' && e.data?.id) this.nodeClick.emit(e.data.id);
  }
}
