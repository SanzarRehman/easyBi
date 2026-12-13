import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { QueryResult } from '@core/api/models';
import { IconComponent } from '../../components/icon/icon.component';
import { CfMarksComponent } from '../cf-marks.component';
import { ChartPoint, PointKey, isSelected, pointKey, sameKey } from '../chart-points';
import { VisualOptions } from '../visual-options';
import { MatrixHeader, MatrixLine, MatrixSort, ROW_HEADER, buildMatrix } from './matrix-model';

/** A click or right-click on a row header or a value cell that stands for dimension values. */
export interface MatrixPointEvent {
  point: ChartPoint;
  event: MouseEvent;
}

/**
 * The MATRIX visual: a pivot table with a row hierarchy (expand / collapse each node, expand all, collapse all),
 * column headers from the column dimensions, server-computed subtotals and totals, sticky headers and first column,
 * sorting by a row header or a total column, conditional formatting and cross-filter clicks.
 */
@Component({
  selector: 'eb-matrix',
  imports: [IconComponent, CfMarksComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let m = model();
    @if (m.levels > 1 || m.notes.length) {
      <div class="bar">
        @if (m.levels > 1) {
          <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="expandAll()" data-test="matrix-expand-all">
            <eb-icon name="chevrons-down" [size]="14" /> Expand all
          </button>
          <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="collapseAll()" data-test="matrix-collapse-all">
            <eb-icon name="chevron-right" [size]="14" /> Collapse all
          </button>
        }
        @for (n of m.notes; track n) {
          <span class="note eb-subtle" role="status" data-test="matrix-note">{{ n }}</span>
        }
      </div>
    }
    <div class="wrap" tabindex="0" [attr.aria-label]="label()">
      <table class="eb-table eb-table--compact matrix" data-test="matrix">
        <caption class="eb-visually-hidden">{{ label() }}</caption>
        <thead>
          @for (hr of m.headers; track $index) {
            <tr>
              @for (h of hr; track $index) {
                <th
                  scope="col"
                  [attr.colspan]="h.colspan"
                  [attr.rowspan]="h.rowspan"
                  [class.corner]="h.kind === 'corner'"
                  [class.is-num]="h.numeric"
                  [class.total]="h.kind === 'total'"
                  [attr.aria-sort]="ariaSort(h)"
                >
                  @if (h.sortBy) {
                    <button type="button" class="sort" (click)="toggleSort(h.sortBy)" [attr.data-sort]="h.sortBy">
                      {{ h.label }}
                      @if (sortIcon(h); as icon) {
                        <eb-icon [name]="icon" [size]="12" />
                      }
                    </button>
                  } @else {
                    {{ h.label }}
                  }
                </th>
              }
            </tr>
          }
        </thead>
        <tbody>
          @for (line of m.lines; track line.key) {
            <tr [class.grand]="line.kind === 'grand'" [class.parent]="line.expandable" [class.is-dim]="dimmed(line)" [attr.data-level]="line.level">
              <th scope="row" class="row-head" [style.padding-left.px]="8 + line.level * 16">
                @if (line.expandable) {
                  <button
                    type="button"
                    class="toggle"
                    [attr.aria-expanded]="line.expanded"
                    [attr.aria-label]="(line.expanded ? 'Collapse ' : 'Expand ') + line.label"
                    (click)="toggle(line.key)"
                  >
                    <eb-icon [name]="line.expanded ? 'chevron-down' : 'chevron-right'" [size]="12" />
                  </button>
                }
                @if (interactive() && line.point) {
                  <button
                    type="button"
                    class="cell-btn"
                    [attr.aria-pressed]="pressed(line.point)"
                    (click)="click($event, line.point)"
                    (contextmenu)="menu($event, line.point)"
                  >
                    {{ line.label }}
                  </button>
                } @else {
                  {{ line.label }}
                }
              </th>
              @for (c of line.cells; track $index) {
                <td
                  [class.is-num]="c.numeric"
                  [class.masked]="c.masked"
                  [class.total]="c.total"
                  [style.background]="c.format?.background ?? null"
                  [style.color]="c.format?.color ?? null"
                  [class.has-bar]="!!c.format?.bar"
                >
                  <eb-cf-marks [format]="c.format" />
                  @if (interactive() && c.point && c.text) {
                    <button type="button" class="cell-btn value" [class.bar-only]="c.format?.hideValue" (click)="click($event, c.point)" (contextmenu)="menu($event, c.point)">
                      {{ c.text }}
                    </button>
                  } @else {
                    <span class="value" [class.bar-only]="c.format?.hideValue">{{ c.text }}</span>
                  }
                </td>
              }
            </tr>
          }
        </tbody>
      </table>
    </div>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      height: 100%;
      min-height: 0;
    }
    .bar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--eb-space-1);
      padding-bottom: var(--eb-space-1);
    }
    .note {
      font-size: var(--eb-fs-xs);
    }
    .wrap {
      flex: 1;
      min-height: 0;
      overflow: auto;
    }
    .matrix {
      border-collapse: separate;
      border-spacing: 0;
    }
    thead {
      position: sticky;
      top: 0;
      z-index: 2;
    }
    thead th {
      background: var(--eb-surface-2);
      white-space: nowrap;
      text-align: center;
    }
    thead th.corner {
      position: sticky;
      left: 0;
      z-index: 3;
      text-align: left;
    }
    th.is-num {
      text-align: right;
    }
    .row-head {
      position: sticky;
      left: 0;
      z-index: 1;
      background: var(--eb-surface);
      text-align: left;
      font-weight: var(--eb-fw-regular);
      white-space: nowrap;
    }
    tr.parent .row-head,
    tr.grand th,
    tr.grand td,
    td.total,
    th.total {
      font-weight: var(--eb-fw-semibold);
    }
    tr.grand th,
    tr.grand td {
      border-top: 2px solid var(--eb-border-strong);
    }
    td {
      position: relative;
      white-space: nowrap;
    }
    td.masked {
      color: var(--eb-masked);
    }
    tr.is-dim td,
    tr.is-dim th {
      opacity: 0.45;
    }
    .value {
      position: relative;
    }
    .bar-only {
      visibility: hidden;
    }
    .toggle {
      display: inline-flex;
      align-items: center;
      padding: 0;
      margin-right: 2px;
      border: 0;
      background: none;
      color: var(--eb-text-2);
      cursor: pointer;
      vertical-align: middle;
    }
    .sort {
      display: inline-flex;
      align-items: center;
      gap: 2px;
      padding: 0;
      border: 0;
      background: none;
      color: inherit;
      font: inherit;
      cursor: pointer;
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
        text-decoration: underline;
      }
      &[aria-pressed='true'] {
        color: var(--eb-accent-text);
        font-weight: var(--eb-fw-semibold);
      }
    }
  `,
})
export class MatrixComponent {
  readonly result = input.required<Pick<QueryResult, 'columns' | 'rows' | 'totals' | 'truncated'>>();
  readonly options = input.required<VisualOptions>();
  readonly interactive = input(false);
  readonly selected = input<readonly PointKey[]>([]);
  readonly label = input('Matrix');
  readonly pointClick = output<MatrixPointEvent>();
  readonly pointMenu = output<MatrixPointEvent>();

  protected readonly collapsed = signal<ReadonlySet<string>>(new Set());
  protected readonly sort = signal<MatrixSort | null>(null);
  protected readonly model = computed(() =>
    buildMatrix({ result: this.result(), options: this.options(), collapsed: this.collapsed(), sort: this.sort() }),
  );

  toggle(key: string): void {
    const next = new Set(this.collapsed());
    if (next.has(key)) next.delete(key);
    else next.add(key);
    this.collapsed.set(next);
  }

  expandAll(): void {
    this.collapsed.set(new Set());
  }

  collapseAll(): void {
    this.collapsed.set(new Set(this.model().parentKeys));
  }

  /** Clicking a header sorts by it ascending, then descending, then back to the report's order. */
  toggleSort(by: string): void {
    const s = this.sort();
    if (!s || s.by !== by) this.sort.set({ by, direction: by === ROW_HEADER ? 'ASC' : 'DESC' });
    else if (s.direction === (by === ROW_HEADER ? 'ASC' : 'DESC')) this.sort.set({ by, direction: by === ROW_HEADER ? 'DESC' : 'ASC' });
    else this.sort.set(null);
  }

  protected sortIcon(h: MatrixHeader): 'sort-asc' | 'sort-desc' | null {
    const s = this.sort();
    return s && s.by === h.sortBy ? (s.direction === 'ASC' ? 'sort-asc' : 'sort-desc') : null;
  }

  protected ariaSort(h: MatrixHeader): string | null {
    if (!h.sortBy) return null;
    const s = this.sort();
    return s && s.by === h.sortBy ? (s.direction === 'ASC' ? 'ascending' : 'descending') : 'none';
  }

  protected dimmed(line: MatrixLine): boolean {
    const selected = this.selected();
    return this.interactive() && selected.length > 0 && !!line.point && !isSelected(pointKey(line.point), selected);
  }

  protected pressed(point: ChartPoint): boolean {
    const key = pointKey(point);
    return this.selected().some((s) => sameKey(s, key));
  }

  protected click(event: MouseEvent, point: ChartPoint): void {
    this.pointClick.emit({ point, event });
  }

  protected menu(event: MouseEvent, point: ChartPoint): void {
    this.pointMenu.emit({ point, event });
  }
}
