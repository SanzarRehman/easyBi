import { CdkMenu, CdkMenuItem } from '@angular/cdk/menu';
import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, inject, input, output, signal, viewChild } from '@angular/core';
import { QueryResult, VisualSpec } from '@core/api/models';
import { ThemeService } from '@core/theme/theme.service';
import { NgxEchartsDirective } from 'ngx-echarts';
import { IconComponent } from '../components/icon/icon.component';
import { IconName } from '../components/icon/icons';
import { SkeletonComponent } from '../components/states/skeleton.component';
import { CfMarksComponent } from './cf-marks.component';
import { buildChartOption, kpiModel, tableModel } from './chart-options';
import { chartNotes } from './chart-notes';
import { ChartPoint, PointKey, cellPoint, chartPoints, highlightOption, isSelected, markIndex, pointKey, rowPoint, sameKey } from './chart-points';
import { chartPalette, echartsTheme } from './chart-theme';
import { CountryIndex, WorldMapService } from './types/world-map';
import { MatrixComponent, MatrixPointEvent } from './matrix/matrix.component';
import { VISUAL_LABELS, normalizeOptions } from './visual-options';

/** An action offered for a data point (right-click, or click when `clickOpensMenu`). */
export interface PointMenuItem {
  id: string;
  label: string;
  icon?: IconName;
}

export interface PointClick {
  point: ChartPoint;
  /** Ctrl or Cmd was held: add to the selection instead of replacing it. */
  additive: boolean;
}

export interface PointMenuChoice {
  action: string;
  point: ChartPoint;
}

/** The parts of an ECharts mouse event this component reads. */
interface EChartsMouse {
  componentType?: string;
  seriesIndex?: number;
  dataIndex?: number;
  /** The clicked data item (tree nodes and map regions carry their own `pointIndex`). */
  data?: unknown;
  event?: { event?: unknown };
}

interface OpenMenu {
  x: number;
  y: number;
  point: ChartPoint;
  items: PointMenuItem[];
  /** Where focus goes back to when the menu closes. */
  returnFocus: HTMLElement | null;
}

const MENU_WIDTH = 220;
const MENU_ITEM_HEIGHT = 32;

/**
 * Renders any report visual from `{visual, result}`: ECharts for charts (lazy-loaded), HTML for TABLE, KPI and
 * MATRIX (shared/charts/matrix). TABLE and MATRIX apply conditional formatting; a TABLE can show a total row.
 * Handles loading, "no rows for you" (row security), empty results, theme switches (re-themes from the tokens)
 * and container resizes. Security banners and warnings are the caller's job; this only marks masked values.
 *
 * With `interactive`, data points become clickable: a click emits `pointClick` (Ctrl/Cmd = additive), a right-click
 * (or a click with `clickOpensMenu`) opens a small menu of `menuFor(point)` actions and emits `pointMenu`. Table
 * dimension cells are buttons (keyboard: Enter clicks, the context-menu key or Shift+F10 opens the menu). Points
 * not in `selected` are faded.
 */
@Component({
  selector: 'eb-chart',
  imports: [NgxEchartsDirective, IconComponent, SkeletonComponent, CdkMenu, CdkMenuItem, MatrixComponent, CfMarksComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(document:pointerdown)': 'outside($event)' },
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
              <span class="kpi__value eb-num" [style.color]="k.color" data-test="kpi-value">{{ k.value }}</span>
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
                  @for (row of t.rows; track $index; let r = $index) {
                    <tr [class.is-dim]="rowDimmed()[r]">
                      @for (cell of row; track $index; let i = $index) {
                        @let f = t.formats.length ? t.formats[r][i] : null;
                        <td
                          [class.is-num]="t.columns[i].numeric"
                          [class.masked]="t.columns[i].masked"
                          [style.background]="f?.background ?? null"
                          [style.color]="f?.color ?? null"
                        >
                          @if (f) {
                            <eb-cf-marks [format]="f" />
                          }
                          @if (f?.hideValue) {
                            <span class="eb-visually-hidden">{{ cell }}</span>
                          } @else if (clickable()[i]) {
                            <button
                              type="button"
                              class="cell-btn"
                              [attr.aria-pressed]="cellSelected(r, i)"
                              (click)="onCell($event, r, i)"
                              (contextmenu)="onCellMenu($event, r, i)"
                            >
                              {{ cell }}
                            </button>
                          } @else {
                            {{ cell }}
                          }
                        </td>
                      }
                    </tr>
                  }
                </tbody>
                @if (t.total; as total) {
                  <tfoot>
                    <tr class="total-row" data-test="table-total">
                      @for (cell of total; track $index; let i = $index) {
                        <td [class.is-num]="t.columns[i].numeric">{{ cell }}</td>
                      }
                    </tr>
                  </tfoot>
                }
              </table>
            </div>
          }
        }
        @case ('MATRIX') {
          <eb-matrix
            [class.is-refreshing]="loading()"
            [result]="result()!"
            [options]="options()"
            [interactive]="interactive()"
            [selected]="selected()"
            [label]="ariaLabel()"
            (pointClick)="onMatrixClick($event)"
            (pointMenu)="onMatrixMenu($event)"
          />
        }
        @default {
          <div
            class="chart"
            [class.is-refreshing]="loading()"
            echarts
            [options]="chartOption()"
            [theme]="theme()"
            [autoResize]="true"
            (chartClick)="onChartClick($event)"
            (chartContextMenu)="onChartMenu($event)"
            role="img"
            [attr.aria-label]="ariaLabel()"
          ></div>
        }
      }
      @if (notes().length) {
        <p class="chart-note" role="status" data-test="chart-note">{{ notes().join(' ') }}</p>
      }
      @if (maskedCount()) {
        <span class="masked-note eb-badge eb-badge--masked" [title]="maskedCount() + ' masked field(s): values are hidden or partly replaced'">
          <eb-icon name="mask" [size]="11" /> Masked
        </span>
      }
    }
    @if (menu(); as m) {
      <div
        #pointMenu
        class="point-menu eb-menu"
        cdkMenu
        [style.left.px]="m.x"
        [style.top.px]="m.y"
        [attr.aria-label]="'Actions for ' + m.point.label"
        (keydown.escape)="closeMenu($event)"
        (keydown.tab)="closeMenu($event)"
        data-test="point-menu"
      >
        <div class="point-menu__head eb-truncate" [title]="m.point.label">{{ m.point.label }}</div>
        @for (item of m.items; track item.id) {
          <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="choose(item.id)" [attr.data-action]="item.id">
            @if (item.icon) {
              <eb-icon [name]="item.icon" />
            }
            {{ item.label }}
          </button>
        }
      </div>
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
      tr.is-dim td {
        opacity: 0.45;
      }
      td {
        position: relative;
      }
      tfoot td {
        position: sticky;
        bottom: 0;
        background: var(--eb-surface-2);
        font-weight: var(--eb-fw-semibold);
        border-top: 2px solid var(--eb-border-strong);
      }
    }
    .cell-btn {
      padding: 0;
      border: 0;
      background: none;
      color: inherit;
      font: inherit;
      text-align: inherit;
      cursor: pointer;
      border-radius: var(--eb-radius-sm);
      &:hover {
        color: var(--eb-accent-text);
        text-decoration: underline;
      }
      &[aria-pressed='true'] {
        color: var(--eb-accent-text);
        font-weight: var(--eb-fw-semibold);
      }
    }
    .chart-note {
      position: absolute;
      left: var(--eb-space-1);
      bottom: 0;
      max-width: calc(100% - var(--eb-space-2));
      margin: 0;
      padding: 1px var(--eb-space-1);
      border-radius: var(--eb-radius-sm);
      background: color-mix(in srgb, var(--eb-surface) 85%, transparent);
      color: var(--eb-text-3);
      font-size: var(--eb-fs-xs);
      overflow: hidden;
      white-space: nowrap;
      text-overflow: ellipsis;
      pointer-events: none;
    }
    .masked-note {
      position: absolute;
      top: 0;
      right: 0;
    }
    .point-menu {
      position: fixed;
      z-index: 1000;
      width: ${MENU_WIDTH}px;
    }
    .point-menu__head {
      padding: var(--eb-space-1) var(--eb-space-2);
      color: var(--eb-text-3);
      font-size: var(--eb-fs-xs);
      font-weight: var(--eb-fw-semibold);
    }
  `,
})
export class ChartComponent {
  private readonly themeService = inject(ThemeService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly worldMap = inject(WorldMapService);

  readonly visual = input.required<Pick<VisualSpec, 'type' | 'options'>>();
  readonly result = input<QueryResult | null>(null);
  readonly loading = input(false);
  readonly placeholder = input('Add fields to see the visual.');
  /** Data points react to clicks (and table dimension cells become buttons). */
  readonly interactive = input(false);
  /** Points to emphasise; the others are faded. Empty: nothing faded. */
  readonly selected = input<readonly PointKey[]>([]);
  /** The actions offered for a point; no menu when null or empty. */
  readonly menuFor = input<((point: ChartPoint) => PointMenuItem[]) | null>(null);
  /** A plain click opens the menu instead of emitting `pointClick`. */
  readonly clickOpensMenu = input(false);
  /** In a TABLE a cell stands for its own value (`cell`) or for every dimension of its row (`row`). */
  readonly tablePoints = input<'cell' | 'row'>('cell');
  readonly pointClick = output<PointClick>();
  readonly pointMenu = output<PointMenuChoice>();

  private readonly pointMenuEl = viewChild('pointMenu', { read: ElementRef });
  private readonly pointMenuDir = viewChild('pointMenu', { read: CdkMenu });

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
  /** MAP: the world map once loaded (fetched the first time a map renders); `geoError` when that failed. */
  private readonly geo = signal<CountryIndex | null>(null);
  private readonly geoError = signal(false);
  /** The points of the chart marks, by series and data index (only for interactive charts). */
  private readonly points = computed(() => {
    const result = this.result();
    if (!result || !this.interactive()) return [];
    return chartPoints({ type: this.type(), options: this.options(), result, palette: [], geo: this.geo() });
  });
  protected readonly chartOption = computed(() => {
    const result = this.result();
    if (!result) return {};
    const option = buildChartOption({ type: this.type(), options: this.options(), result, palette: this.palette(), geo: this.geo() }) ?? {};
    return this.interactive() ? highlightOption(option, this.points(), this.selected()) : option;
  });
  protected readonly kpi = computed(() => {
    const result = this.result();
    return result ? kpiModel(result, this.options()) : null;
  });
  protected readonly table = computed(() => {
    const result = this.result();
    return result ? tableModel(result, this.options()) : null;
  });
  /** Which table columns are clickable (dimensions of an interactive table). */
  protected readonly clickable = computed(() => {
    const result = this.result();
    if (!result || !this.interactive()) return [];
    return result.columns.map((c) => c.role === 'DIMENSION');
  });
  protected readonly rowDimmed = computed(() => {
    const result = this.result();
    const selected = this.selected();
    if (!result || !this.interactive() || !selected.length) return [];
    return result.rows.map((_, r) => {
      const p = rowPoint(result, r);
      return !!p && !isSelected(pointKey(p), selected);
    });
  });
  /** Notes under the chart (unplaced map locations, forecast fallbacks, the map loading). */
  protected readonly notes = computed(() => {
    const result = this.result();
    if (!result) return [];
    if (this.type() === 'MAP' && !this.geo()) return [this.geoError() ? 'The world map could not be loaded.' : 'Loading the map…'];
    return chartNotes({ type: this.type(), options: this.options(), result, palette: [], geo: this.geo() });
  });
  protected readonly maskedCount = computed(() => this.result()?.columns.filter((c) => c.masked).length ?? 0);
  protected readonly ariaLabel = computed(() => {
    const result = this.result();
    const title = this.options().title.text;
    const kind = VISUAL_LABELS[this.type()];
    const cols = result?.columns.map((c) => c.label).join(', ') ?? '';
    return `${title ? title + ' — ' : ''}${kind} of ${cols}${result ? `, ${result.rows.length} rows` : ''}`;
  });

  protected readonly menu = signal<OpenMenu | null>(null);

  constructor() {
    effect(() => {
      const dir = this.pointMenuDir();
      if (dir) dir.focusFirstItem('keyboard');
    });
    // Maps load the world outlines the first time one renders.
    effect(() => {
      if (this.type() !== 'MAP' || this.geo() || this.geoError()) return;
      this.worldMap.load().then(
        (index) => this.geo.set(index),
        () => this.geoError.set(true),
      );
    });
    // A new result invalidates an open menu (its point may be gone).
    effect(() => {
      this.result();
      this.menu.set(null);
    });
  }

  protected onChartClick(e: EChartsMouse): void {
    const p = this.chartPoint(e);
    if (!p) return;
    const native = e.event?.event as MouseEvent | undefined;
    if (this.clickOpensMenu()) {
      this.openMenu(p, native?.clientX ?? 0, native?.clientY ?? 0, null);
      return;
    }
    this.pointClick.emit({ point: p, additive: !!(native?.ctrlKey || native?.metaKey) });
  }

  protected onChartMenu(e: EChartsMouse): void {
    const p = this.chartPoint(e);
    const native = e.event?.event as MouseEvent | undefined;
    if (!p || !this.items(p).length) return;
    native?.preventDefault();
    this.openMenu(p, native?.clientX ?? 0, native?.clientY ?? 0, null);
  }

  protected onCell(event: MouseEvent, row: number, col: number): void {
    const p = this.tablePoint(row, col);
    if (!p) return;
    if (this.clickOpensMenu()) {
      this.openAt(p, event.currentTarget as HTMLElement);
      return;
    }
    this.pointClick.emit({ point: p, additive: event.ctrlKey || event.metaKey });
  }

  protected onCellMenu(event: MouseEvent, row: number, col: number): void {
    const p = this.tablePoint(row, col);
    if (!p || !this.items(p).length) return;
    event.preventDefault();
    const target = event.currentTarget as HTMLElement;
    // The context-menu key gives no pointer position: place the menu under the cell.
    if (!event.clientX && !event.clientY) this.openAt(p, target);
    else this.openMenu(p, event.clientX, event.clientY, target);
  }

  protected onMatrixClick(e: MatrixPointEvent): void {
    if (this.clickOpensMenu()) {
      this.openAt(e.point, e.event.currentTarget as HTMLElement);
      return;
    }
    this.pointClick.emit({ point: e.point, additive: e.event.ctrlKey || e.event.metaKey });
  }

  protected onMatrixMenu(e: MatrixPointEvent): void {
    if (!this.items(e.point).length) return;
    e.event.preventDefault();
    const target = e.event.currentTarget as HTMLElement;
    if (!e.event.clientX && !e.event.clientY) this.openAt(e.point, target);
    else this.openMenu(e.point, e.event.clientX, e.event.clientY, target);
  }

  protected cellSelected(row: number, col: number): boolean {
    const selected = this.selected();
    const p = selected.length ? this.tablePoint(row, col) : null;
    return !!p && selected.some((s) => sameKey(s, pointKey(p)));
  }

  protected choose(action: string): void {
    const m = this.menu();
    if (!m) return;
    this.menu.set(null);
    m.returnFocus?.focus();
    this.pointMenu.emit({ action, point: m.point });
  }

  protected closeMenu(event?: Event): void {
    const m = this.menu();
    if (!m) return;
    event?.stopPropagation();
    if (event?.type === 'keydown' && (event as KeyboardEvent).key === 'Escape') event.preventDefault();
    this.menu.set(null);
    m.returnFocus?.focus();
  }

  protected outside(event: Event): void {
    if (!this.menu()) return;
    const el = this.pointMenuEl()?.nativeElement as HTMLElement | undefined;
    if (el && event.target instanceof Node && el.contains(event.target)) return;
    this.menu.set(null);
  }

  private chartPoint(e: EChartsMouse): ChartPoint | null {
    if (!this.interactive() || e.componentType !== 'series' || e.seriesIndex === undefined || e.dataIndex === undefined) return null;
    return this.points()[e.seriesIndex]?.[markIndex(e.data, e.dataIndex)] ?? null;
  }

  private tablePoint(row: number, col: number): ChartPoint | null {
    const result = this.result();
    if (!result) return null;
    return this.tablePoints() === 'row' ? rowPoint(result, row) : cellPoint(result, row, col);
  }

  private items(p: ChartPoint): PointMenuItem[] {
    return this.menuFor()?.(p) ?? [];
  }

  private openAt(p: ChartPoint, target: HTMLElement): void {
    const box = target.getBoundingClientRect();
    this.openMenu(p, box.left, box.bottom, target);
  }

  private openMenu(p: ChartPoint, clientX: number, clientY: number, returnFocus: HTMLElement | null): void {
    const items = this.items(p);
    if (!items.length) return;
    const doc = this.host.nativeElement.ownerDocument;
    const width = doc.defaultView?.innerWidth ?? 1024;
    const height = doc.defaultView?.innerHeight ?? 768;
    const menuHeight = (items.length + 1) * MENU_ITEM_HEIGHT + 12;
    const x = Math.max(4, Math.min(clientX, width - MENU_WIDTH - 4));
    const y = Math.max(4, Math.min(clientY, height - menuHeight - 4));
    this.menu.set({ x, y, point: p, items, returnFocus: returnFocus ?? (doc.activeElement as HTMLElement | null) });
  }
}
