import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { DashboardReportRef, DashboardTile, TileResult } from '@core/api/models';
import { ChartComponent } from '@shared/charts/chart.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { renderMarkdown } from '@shared/text/markdown';
import { tileTitle } from './dashboard-common';

/**
 * One dashboard tile: a report visual (eb-chart) with its own error / unavailable / truncated states, or a
 * Markdown text block. In view mode the header has a menu (open report, refresh, full screen); in edit mode the
 * editor projects its controls into the header (`[tile-controls]`).
 */
@Component({
  selector: 'eb-dashboard-tile',
  imports: [ChartComponent, IconComponent, RouterLink, CdkMenu, CdkMenuItem, CdkMenuTrigger],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dashboard-tile.component.html',
  styleUrl: './dashboard-tile.component.scss',
})
export class DashboardTileComponent {
  readonly tile = input.required<DashboardTile>();
  readonly report = input<DashboardReportRef | null>(null);
  readonly result = input<TileResult | null>(null);
  readonly loading = input(false);
  readonly editing = input(false);
  /** Offer "Explain with AI" in the menu (the AI assistant is on). */
  readonly explainable = input(false);
  readonly explain = output<void>();
  readonly refresh = output<void>();
  readonly fullscreen = output<void>();

  protected readonly title = computed(() => tileTitle(this.tile(), this.report()));
  protected readonly html = computed(() => (this.tile().type === 'TEXT' ? renderMarkdown(this.tile().markdown) : ''));
  protected readonly visual = computed(() => this.report()?.visual ?? { type: 'TABLE' as const, options: {} });
  protected readonly notes = computed(() => {
    const r = this.result()?.result;
    if (!r) return [];
    const notes = [...r.warnings];
    if (r.truncated) notes.unshift(`Showing the first ${r.rowCount} rows; more rows exist.`);
    if (r.appliedSecurity.rowFilters.length) notes.push('Row filters for your access are applied.');
    return notes;
  });
  protected readonly unavailable = computed(() => {
    const t = this.tile();
    if (t.type !== 'REPORT') return null;
    const r = this.report();
    if (!r) return 'This report is not available.';
    return r.available ? null : r.unavailableReason || 'This report is not available.';
  });
  protected readonly errorText = computed(() => {
    const r = this.result();
    if (!r?.error) return null;
    return r.errorStatus === 403 ? `No access: ${r.error}` : r.error;
  });
}
