import { ChangeDetectionStrategy, Component, computed, input, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { GraphApi } from '@core/api/graph-api.service';
import { GraphNode, ImpactResult } from '@core/api/graph-models';
import { ApiError } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { IconName } from '@shared/components/icon/icons';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { nodeLink, nodeTitle } from '../graph-chart';

interface Group {
  key: keyof Pick<ImpactResult, 'views' | 'datasets' | 'reports' | 'dashboards'>;
  label: string;
  icon: IconName;
}

const GROUPS: readonly Group[] = [
  { key: 'views', label: 'Views', icon: 'view' },
  { key: 'datasets', label: 'Datasets', icon: 'layers' },
  { key: 'reports', label: 'Reports', icon: 'chart' },
  { key: 'dashboards', label: 'Dashboards', icon: 'dashboard' },
];

/**
 * What breaks if a table (or one of its columns) changes: the views, datasets, reports and dashboards that depend
 * on it, with links. A column selector narrows it to one column.
 */
@Component({
  selector: 'eb-impact-panel',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<section class="impact" aria-labelledby="impact-heading">
    <div class="bar">
      <h2 id="impact-heading">Impact</h2>
      <span class="eb-spacer"></span>
      @if (columns().length) {
        <label for="impact-column" class="eb-subtle">Of</label>
        <select id="impact-column" class="eb-select eb-input--sm pick" (change)="columnId.set(+$any($event.target).value || null)" data-test="impact-column">
          <option value="" [selected]="columnId() === null">The whole table</option>
          @for (c of columns(); track c.id) {
            <option [value]="c.id" [selected]="c.id === columnId()">Column {{ c.name }}</option>
          }
        </select>
      }
    </div>
    @if (impact.error(); as error) {
      @if (isNotFound(error)) {
        <eb-empty-state icon="info" [compact]="true" title="No impact information" message="Impact covers the schemas in the graph scope." />
      } @else {
        <eb-error-state [error]="error" title="Could not load the impact" (retry)="impact.reload()" />
      }
    } @else if (!impact.value()) {
      <eb-skeleton [rows]="3" />
    } @else {
      @let r = impact.value()!;
      @if (!total()) {
        <eb-empty-state icon="check-circle" [compact]="true" title="Nothing depends on it" message="No view, dataset, report or dashboard uses it: changing it breaks nothing in EasyBI." />
      } @else {
        <p class="eb-muted summary" data-test="impact-summary">{{ total() }} {{ total() === 1 ? 'object depends' : 'objects depend' }} on {{ columnId() === null ? 'this table' : 'this column' }}.</p>
        <div class="groups">
          @for (g of groups; track g.key) {
            @if (r[g.key].length) {
              <div class="group" [attr.data-test]="'impact-' + g.key">
                <h3><eb-icon [name]="g.icon" [size]="14" /> {{ g.label }} <span class="eb-subtle eb-num">({{ r[g.key].length }})</span></h3>
                <ul role="list">
                  @for (n of r[g.key]; track n.uid) {
                    <li>
                      @if (link(n); as to) {
                        <a [routerLink]="to.path" [queryParams]="to.query">{{ title(n) }}</a>
                      } @else {
                        {{ title(n) }}
                      }
                      @if (isDraft(n)) {
                        <span class="eb-badge">Draft</span>
                      }
                    </li>
                  }
                </ul>
              </div>
            }
          }
        </div>
      }
      @if (r.truncated) {
        <p class="eb-subtle note">Only the first objects are listed.</p>
      }
    }
  </section>`,
  styles: `
    .bar {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      margin-bottom: var(--eb-space-2);
      h2 {
        margin: 0;
        font-size: var(--eb-fs-md);
      }
    }
    .pick {
      width: auto;
      max-width: 260px;
    }
    .summary {
      margin: 0 0 var(--eb-space-2);
    }
    .groups {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
      gap: var(--eb-space-3);
    }
    .group {
      padding: var(--eb-space-3);
      border: 1px solid var(--eb-border-subtle);
      border-radius: var(--eb-radius);
      h3 {
        display: flex;
        align-items: center;
        gap: var(--eb-space-1);
        margin: 0 0 var(--eb-space-2);
        font-size: var(--eb-fs-base);
      }
      ul {
        margin: 0;
        padding: 0;
        list-style: none;
      }
      li {
        display: flex;
        align-items: center;
        gap: var(--eb-space-2);
        padding: 2px 0;
      }
    }
    .note {
      font-size: var(--eb-fs-sm);
    }
  `,
})
export class ImpactPanelComponent {
  private readonly api = inject(GraphApi);
  readonly tableId = input.required<number>();
  /** Columns of the table, for the column selector (optional). */
  readonly columns = input<readonly { id: number; name: string }[]>([]);

  protected readonly groups = GROUPS;
  protected readonly columnId = signal<number | null>(null);
  protected readonly impact = rxResource({
    request: () => ({ tableId: this.tableId(), columnId: this.columnId() }),
    loader: ({ request }) =>
      request.columnId === null ? this.api.impact('TABLE', request.tableId) : this.api.impact('COLUMN', request.columnId),
  });
  protected readonly total = computed(() => {
    const r = this.impact.value();
    return r ? GROUPS.reduce((sum, g) => sum + r[g.key].length, 0) : 0;
  });

  protected readonly title = nodeTitle;
  protected readonly link = nodeLink;

  protected isDraft(node: GraphNode): boolean {
    const p = node.properties ?? {};
    return p['published'] === false || p['status'] === 'DRAFT';
  }

  protected isNotFound(error: unknown): boolean {
    return error instanceof ApiError && error.isNotFound;
  }
}
