import { ChangeDetectionStrategy, Component, computed, effect, inject, input, numberAttribute, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { lineageType } from '../graph-labels';
import { ImpactPanelComponent } from './impact-panel.component';
import { LineagePanelComponent } from './lineage-panel.component';

const TYPE_LABELS: Record<string, string> = {
  TABLE: 'Table',
  COLUMN: 'Column',
  DATASET: 'Dataset',
  REPORT: 'Report',
  DASHBOARD: 'Dashboard',
};

/** Stand-alone lineage (/catalog/lineage/:type/:id), linked from dataset, report and dashboard pages. */
@Component({
  selector: 'eb-lineage-page',
  imports: [RouterLink, PageHeaderComponent, EmptyStateComponent, LineagePanelComponent, ImpactPanelComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page">
    @if (kind(); as k) {
      <eb-page-header [title]="label() + ' lineage'" subtitle="Where the data comes from and what uses it. Select an object to open it." />
      <div class="stack">
        <eb-lineage-panel [type]="k" [id]="id()" [showRoot]="true" />
        @if (k === 'TABLE') {
          <eb-impact-panel [tableId]="id()" />
        }
      </div>
    } @else {
      <eb-empty-state icon="lineage" title="Unknown lineage type" message="Lineage exists for tables, columns, datasets, reports and dashboards.">
        <a class="eb-btn" routerLink="/catalog">Back to the catalog</a>
      </eb-empty-state>
    }
  </div>`,
  styles: `
    .stack {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-6);
    }
  `,
})
export class LineagePageComponent {
  private readonly breadcrumbs = inject(BreadcrumbService);
  readonly type = input<string>('');
  readonly id = input.required<number, unknown>({ transform: numberAttribute });

  protected readonly kind = computed(() => lineageType(this.type()));
  protected readonly label = computed(() => TYPE_LABELS[this.kind() ?? ''] ?? 'Object');

  constructor() {
    effect(() => {
      const label = this.label();
      untracked(() =>
        this.breadcrumbs.set([
          { label: 'Data catalog', url: '/catalog' },
          { label: `${label} lineage`, url: null },
        ]),
      );
    });
  }
}
