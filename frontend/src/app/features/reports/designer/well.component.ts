import { CdkDrag, CdkDragDrop, CdkDragHandle, CdkDropList } from '@angular/cdk/drag-drop';
import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { DatasetField, QueryAggregation, TimeGrain } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { WellItem, WellSpec } from '@shared/charts/visual-options';
import { aggregationLabel, allowedAggregations, allowedTimeGrains, timeGrainLabel, wellItemLabel } from '@shared/query/query-builder';

/** What is being dragged in the designer: a dataset field from the field list, or a chip from a well. */
export type DragPayload = { kind: 'field'; field: DatasetField | null } | { kind: 'chip'; well: WellSpec['id']; index: number };

export interface ItemChange {
  index: number;
  patch: Partial<WellItem>;
}

/**
 * One well (Axis, Legend, Values, …): a CDK drop list of chips. Each chip has its aggregation (measures) or time
 * grain (dates) picker, and keyboard alternatives to dragging: move up / down and remove buttons.
 */
@Component({
  selector: 'eb-well',
  imports: [CdkDropList, CdkDrag, CdkDragHandle, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<section class="well" [attr.aria-labelledby]="listId() + '-label'">
    <div class="head">
      <span class="name" [id]="listId() + '-label'">{{ spec().label }}</span>
      <span class="eb-subtle eb-num">{{ items().length }}{{ spec().max < 20 ? ' / ' + spec().max : '' }}</span>
    </div>
    <ul
      class="list"
      cdkDropList
      [id]="listId()"
      [cdkDropListData]="spec().id"
      (cdkDropListDropped)="dropped.emit($event)"
      [attr.aria-label]="spec().label + ': ' + (items().length ? items().length + ' field(s)' : 'empty')"
    >
      @for (item of items(); track $index; let i = $index; let first = $first; let last = $last) {
        <li class="chip" cdkDrag [cdkDragData]="chipData(i)" [class.invalid]="!known(item)">
          <span class="grip" cdkDragHandle aria-hidden="true"><eb-icon name="grip" [size]="12" /></span>
          <span class="label eb-truncate" [title]="chipLabel(item)">{{ chipLabel(item) }}</span>
          @if (spec().kind === 'measure') {
            <label class="eb-visually-hidden" [for]="listId() + '-agg-' + i">Aggregation of {{ chipLabel(item) }}</label>
            <select class="eb-select eb-input--sm pick" [id]="listId() + '-agg-' + i" [value]="item.aggregation ?? ''" (change)="setAggregation(i, $any($event.target).value)">
              @for (a of aggregations(item); track a) {
                <option [value]="a" [selected]="a === item.aggregation">{{ aggLabel(a) }}</option>
              }
            </select>
          } @else if (grains(item).length) {
            <label class="eb-visually-hidden" [for]="listId() + '-grain-' + i">Time grain of {{ chipLabel(item) }}</label>
            <select class="eb-select eb-input--sm pick" [id]="listId() + '-grain-' + i" [value]="item.timeGrain ?? ''" (change)="setGrain(i, $any($event.target).value)">
              <option value="" [selected]="!item.timeGrain">Exact value</option>
              @for (g of grains(item); track g) {
                <option [value]="g" [selected]="g === item.timeGrain">{{ grainLabel(g) }}</option>
              }
            </select>
          }
          <span class="tools">
            @if (!(first && last)) {
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [disabled]="first" (click)="move.emit({ from: i, to: i - 1 })" [attr.aria-label]="'Move ' + chipLabel(item) + ' up'">
                <eb-icon name="chevron-up" [size]="12" />
              </button>
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [disabled]="last" (click)="move.emit({ from: i, to: i + 1 })" [attr.aria-label]="'Move ' + chipLabel(item) + ' down'">
                <eb-icon name="chevron-down" [size]="12" />
              </button>
            }
            <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="remove.emit(i)" [attr.aria-label]="'Remove ' + chipLabel(item) + ' from ' + spec().label">
              <eb-icon name="x" [size]="12" />
            </button>
          </span>
        </li>
      } @empty {
        <li class="empty">{{ spec().hint }} — drag a field here, or use a field's “+”.</li>
      }
    </ul>
  </section>`,
  styleUrl: './well.component.scss',
})
export class WellComponent {
  readonly spec = input.required<WellSpec>();
  readonly items = input.required<readonly WellItem[]>();
  readonly fields = input.required<readonly DatasetField[]>();
  readonly dropped = output<CdkDragDrop<WellSpec['id'], unknown, DragPayload>>();
  readonly changed = output<ItemChange>();
  readonly remove = output<number>();
  readonly move = output<{ from: number; to: number }>();

  protected readonly listId = computed(() => `eb-well-${this.spec().id}`);
  private readonly byName = computed(() => new Map(this.fields().map((f) => [f.name, f])));

  protected chipData(index: number): DragPayload {
    return { kind: 'chip', well: this.spec().id, index };
  }

  protected known(item: WellItem): boolean {
    return !item.field || this.byName().has(item.field);
  }

  protected chipLabel(item: WellItem): string {
    return wellItemLabel(item, this.spec().kind, (name) => this.byName().get(name)?.label ?? name);
  }

  protected aggregations(item: WellItem): QueryAggregation[] {
    return allowedAggregations(item.field ? (this.byName().get(item.field) ?? null) : null);
  }

  protected grains(item: WellItem): TimeGrain[] {
    return item.field ? allowedTimeGrains(this.byName().get(item.field) ?? null) : [];
  }

  protected aggLabel(a: QueryAggregation): string {
    return aggregationLabel(a);
  }

  protected grainLabel(g: TimeGrain): string {
    return timeGrainLabel(g);
  }

  setAggregation(index: number, value: string): void {
    this.changed.emit({ index, patch: { aggregation: value as QueryAggregation } });
  }

  setGrain(index: number, value: string): void {
    this.changed.emit({ index, patch: { timeGrain: (value || null) as TimeGrain | null } });
  }
}
