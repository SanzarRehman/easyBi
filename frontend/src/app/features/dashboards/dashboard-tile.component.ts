import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { DashboardReportRef, DashboardTile, DrillThroughTarget, TileResult } from '@core/api/models';
import { ChartComponent, PointClick, PointMenuChoice, PointMenuItem } from '@shared/charts/chart.component';
import { ChartPoint, PointKey, filterablePoint, pointKey, sameKey } from '@shared/charts/chart-points';
import { PointsDialogComponent, PointsDialogData } from '@shared/charts/points-dialog.component';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { DrillState, canDrillDown, canDrillUp, drillPointValue, drillTrail, drilledVisual, isHierarchyDrill } from '@shared/query/drill';
import { drillThroughItems, targetOfChoice } from '@shared/query/drill-through';
import { renderMarkdown } from '@shared/text/markdown';
import { tileTitle } from './dashboard-common';

/**
 * One dashboard tile: a report visual (eb-chart) with its own error / unavailable / truncated states, or a
 * Markdown text block. In view mode the header has a menu (open report, refresh, full screen, data points); in edit
 * mode the editor projects its controls into the header (`[tile-controls]`).
 *
 * When `interactive`, a click on a data point selects it for cross-filtering (`select`, Ctrl/Cmd adds), or drills
 * into it in drill mode; a right-click offers the same plus "Show details" and "Drill through → <report>" for the
 * `drillThroughTargets` the point carries fields of. A date or dataset hierarchy (`drill`) adds a small toolbar:
 * drill up, drill mode, expand to the next level.
 */
@Component({
  selector: 'eb-dashboard-tile',
  imports: [ChartComponent, IconComponent, RouterLink, CdkMenu, CdkMenuItem, CdkMenuTrigger],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dashboard-tile.component.html',
  styleUrl: './dashboard-tile.component.scss',
})
export class DashboardTileComponent {
  private readonly dialogs = inject(DialogService);

  readonly tile = input.required<DashboardTile>();
  readonly report = input<DashboardReportRef | null>(null);
  readonly result = input<TileResult | null>(null);
  readonly loading = input(false);
  readonly editing = input(false);
  /** Offer "Explain with AI" in the menu (the AI assistant is on). */
  readonly explainable = input(false);
  /** Data points can be clicked (cross-filter, drill, details). */
  readonly interactive = input(false);
  /** This tile's selected points (highlighted; the rest fade). */
  readonly selected = input<readonly PointKey[]>([]);
  /** The tile's date hierarchy state; null when its visual cannot drill. */
  readonly drill = input<DrillState | null>(null);
  /** Shown in an embed: no links into the app and no "Show details". */
  readonly embedded = input(false);
  /** A note such as "Not filtered by State: TX". */
  readonly hint = input<string | null>(null);
  /** Reports a point can drill through to (never in an embed). */
  readonly drillThroughTargets = input<readonly DrillThroughTarget[]>([]);
  readonly explain = output<void>();
  readonly refresh = output<void>();
  readonly fullscreen = output<void>();
  readonly select = output<PointClick>();
  readonly clearSelection = output<void>();
  readonly drillDown = output<ChartPoint>();
  readonly drillUp = output<void>();
  readonly expand = output<void>();
  readonly details = output<ChartPoint>();
  /** Export this tile's data with the dashboard's active filters and selections: CSV of the shown rows, or Excel from the server. */
  readonly exportData = output<'CSV' | 'XLSX'>();
  readonly drillThrough = output<{ target: DrillThroughTarget; point: ChartPoint }>();

  /** In drill mode a click drills into the point instead of selecting it. */
  protected readonly drillMode = signal(false);

  protected readonly title = computed(() => tileTitle(this.tile(), this.report()));
  protected readonly html = computed(() => (this.tile().type === 'TEXT' ? renderMarkdown(this.tile().markdown) : ''));
  protected readonly visual = computed(() => drilledVisual(this.report()?.visual ?? { type: 'TABLE' as const, options: {} }, this.drill()));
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
  protected readonly live = computed(() => this.interactive() && !this.editing());
  protected readonly canUp = computed(() => canDrillUp(this.drill()));
  protected readonly canDown = computed(() => canDrillDown(this.drill()));
  protected readonly trail = computed(() => drillTrail(this.drill()));
  protected readonly trailIcon = computed(() => (isHierarchyDrill(this.drill()) ? 'layers' : 'calendar'));
  /** Data points exist to act on (not for KPI cards, gauges or empty results). */
  protected readonly hasPoints = computed(() => {
    const r = this.result()?.result;
    return this.live() && this.visual().type !== 'KPI' && this.visual().type !== 'GAUGE' && !!r?.rows.length;
  });

  /** The actions for one point (right-click menu and the data points dialog). */
  protected readonly menuFor = (p: ChartPoint): PointMenuItem[] => {
    const items: PointMenuItem[] = [];
    const usable = filterablePoint(p, this.report()?.query);
    if (usable) {
      const key = pointKey(usable);
      const selected = this.selected().some((s) => sameKey(s, key));
      items.push(selected ? { id: 'select', label: 'Clear selection', icon: 'x' } : { id: 'select', label: 'Filter other tiles', icon: 'filter' });
      if (!selected && this.selected().length) items.push({ id: 'add', label: 'Add to selection', icon: 'plus' });
    }
    if (this.drillValue(p)) items.push({ id: 'drill', label: 'Drill down', icon: 'arrow-down' });
    if (usable && !this.embedded()) items.push({ id: 'details', label: 'Show details', icon: 'table' });
    if (!this.embedded()) items.push(...drillThroughItems(this.drillThroughTargets(), p));
    return items;
  };

  protected onPointClick(click: PointClick): void {
    if (this.drillMode() && this.drillValue(click.point)) {
      this.drillDown.emit(click.point);
      return;
    }
    const usable = filterablePoint(click.point, this.report()?.query);
    if (usable) this.select.emit({ point: usable, additive: click.additive });
  }

  protected onPointMenu(choice: PointMenuChoice): void {
    const usable = filterablePoint(choice.point, this.report()?.query);
    switch (choice.action) {
      case 'select':
      case 'add':
        if (usable) this.select.emit({ point: usable, additive: choice.action === 'add' });
        break;
      case 'drill':
        this.drillDown.emit(choice.point);
        break;
      case 'details':
        if (usable) this.details.emit(usable);
        break;
      default: {
        const target = this.embedded() ? null : targetOfChoice(this.drillThroughTargets(), choice.action);
        if (target) this.drillThrough.emit({ target, point: choice.point });
      }
    }
  }

  protected toggleDrillMode(): void {
    this.drillMode.update((on) => !on);
  }

  /** Opens the data points table: the keyboard way to the point actions. */
  protected openPoints(): void {
    const result = this.result()?.result;
    if (!result) return;
    const data: PointsDialogData = { title: this.title(), result, items: this.menuFor };
    this.dialogs
      .open<PointMenuChoice, PointsDialogData>(PointsDialogComponent, data, { width: '760px', maxWidth: '94vw' })
      .closed.subscribe((choice) => choice && this.onPointMenu(choice));
  }

  /** Whether the point has a value of the drilled column the tile can drill into. */
  private drillValue(p: ChartPoint): boolean {
    return drillPointValue(this.drill(), p) !== null;
  }
}
