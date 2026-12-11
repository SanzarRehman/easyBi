import { ChangeDetectionStrategy, Component, computed, effect, input, signal, untracked } from '@angular/core';
import { ImportCounts, PLAN_ACTIONS, PlanAction, PlanRow } from '@core/api/metadata-io-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ACTION_META, filterPlan, sortPlan } from '../metadata-meta';

export const PLAN_PAGE_SIZE = 50;

/**
 * The plan of an import: counts per action as toggle chips (they filter the table), a text filter and the rows,
 * errors and conflicts first, 50 per page.
 */
@Component({
  selector: 'eb-plan-table',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './plan-table.component.html',
  styleUrl: './plan-table.component.scss',
})
export class PlanTableComponent {
  readonly rows = input.required<PlanRow[]>();
  readonly counts = input.required<ImportCounts>();
  readonly idPrefix = input('plan');

  protected readonly actions = PLAN_ACTIONS;
  protected readonly meta = ACTION_META;
  protected readonly pageSize = PLAN_PAGE_SIZE;

  readonly selected = signal<PlanAction[]>([]);
  readonly text = signal('');
  readonly page = signal(0);

  protected readonly sorted = computed(() => sortPlan(this.rows()));
  protected readonly filtered = computed(() => filterPlan(this.sorted(), { actions: this.selected(), text: this.text() }));
  protected readonly pages = computed(() => Math.max(1, Math.ceil(this.filtered().length / PLAN_PAGE_SIZE)));
  protected readonly visible = computed(() => this.filtered().slice(this.page() * PLAN_PAGE_SIZE, (this.page() + 1) * PLAN_PAGE_SIZE));
  protected readonly range = computed(() => {
    const total = this.filtered().length;
    if (!total) return '';
    const from = this.page() * PLAN_PAGE_SIZE + 1;
    return `${from}–${Math.min(total, from + PLAN_PAGE_SIZE - 1)} of ${total} rows`;
  });

  constructor() {
    // A new plan starts unfiltered.
    effect(() => {
      this.rows();
      untracked(() => {
        this.selected.set([]);
        this.text.set('');
        this.page.set(0);
      });
    });
  }

  toggle(action: PlanAction): void {
    this.selected.update((s) => (s.includes(action) ? s.filter((a) => a !== action) : [...s, action]));
    this.page.set(0);
  }

  search(value: string): void {
    this.text.set(value);
    this.page.set(0);
  }

  go(page: number): void {
    this.page.set(Math.min(Math.max(0, page), this.pages() - 1));
  }

  protected count(action: PlanAction): number {
    return this.counts()[ACTION_META[action].count];
  }
}
