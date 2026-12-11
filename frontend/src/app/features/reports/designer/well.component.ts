import { CdkDrag, CdkDragDrop, CdkDragHandle, CdkDropList } from '@angular/cdk/drag-drop';
import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { ModifierType, QueryAggregation, TimeGrain } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { WellItem, WellSpec } from '@shared/charts/visual-options';
import { MODIFIER_GROUPS, defaultModifier, modifierLabel, modifierShortLabel, modifierUnavailable } from '@shared/query/modifiers';
import { DesignerField, aggregationLabel, allowedAggregations, allowedTimeGrains, timeGrainLabel, wellItemLabel } from '@shared/query/query-builder';

/** What is being dragged in the designer: a dataset field from the field list, or a chip from a well. */
export type DragPayload = { kind: 'field'; field: DesignerField | null } | { kind: 'chip'; well: WellSpec['id']; index: number };

export interface ItemChange {
  index: number;
  patch: Partial<WellItem>;
}

/** The query's dimensions, for "Show value as" (labels and which ones are dates). */
export interface ModifierContext {
  dimensions: number;
  dateDimensions: number;
  dimensionLabel: (name: string) => string;
}

/**
 * One well (Axis, Legend, Values, …): a CDK drop list of chips. Each chip has its aggregation (measures) or time
 * grain (dates) picker, keyboard alternatives to dragging (move up / down, remove), and on measures a
 * "Show value as" menu (percent of total, running total, rank, …; "More options…" asks the designer for the dialog).
 * Errors the server placed on an item show under its chip.
 */
@Component({
  selector: 'eb-well',
  imports: [CdkDropList, CdkDrag, CdkDragHandle, CdkMenu, CdkMenuItem, CdkMenuTrigger, IconComponent],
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
        <li class="chip" cdkDrag [cdkDragData]="chipData(i)" [class.invalid]="!known(item) || !!errors()[i]" [attr.data-chip]="item.field ?? 'row_count'">
          <span class="grip" cdkDragHandle aria-hidden="true"><eb-icon name="grip" [size]="12" /></span>
          @if (isFormula(item)) {
            <eb-icon class="fx" name="formula" [size]="12" label="Formula" />
          }
          <span class="label eb-truncate" [title]="chipLabel(item)">{{ chipLabel(item) }}</span>
          @if (spec().kind === 'measure') {
            @if (aggregations(item).length) {
              <label class="eb-visually-hidden" [for]="listId() + '-agg-' + i">Aggregation of {{ chipLabel(item) }}</label>
              <select class="eb-select eb-input--sm pick" [id]="listId() + '-agg-' + i" [value]="item.aggregation ?? ''" (change)="setAggregation(i, $any($event.target).value)">
                @for (a of aggregations(item); track a) {
                  <option [value]="a" [selected]="a === item.aggregation">{{ aggLabel(a) }}</option>
                }
              </select>
            }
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
            @if (spec().kind === 'measure') {
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [class.on]="!!item.modifier" [cdkMenuTriggerFor]="showAs"
                [attr.aria-label]="'Show ' + chipLabel(item) + ' as…'" title="Show value as" data-test="measure-options">
                <eb-icon name="sliders" [size]="12" />
              </button>
              <ng-template #showAs>
                <div class="eb-menu show-as" cdkMenu [attr.aria-label]="'Show ' + chipLabel(item) + ' as'">
                  <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="setModifier(i, null)" data-modifier="NONE">
                    <eb-icon [name]="!item.modifier ? 'check' : 'x'" [size]="12" [class.blank]="!!item.modifier" /> No calculation
                  </button>
                  @for (g of modifierGroups; track g.label) {
                    <div class="eb-menu__sep" role="separator"></div>
                    <div class="group-label" aria-hidden="true">{{ g.label }}</div>
                    @for (t of g.types; track t) {
                      @let reason = unavailable(item, t);
                      <button type="button" class="eb-menu__item" cdkMenuItem [cdkMenuItemDisabled]="!!reason" (cdkMenuItemTriggered)="pickModifier(i, item, t)"
                        [attr.data-modifier]="t" [attr.aria-label]="shortLabel(t) + (reason ? ' (' + reason + ')' : '')">
                        <eb-icon name="check" [size]="12" [class.blank]="item.modifier?.type !== t" />
                        <span class="eb-truncate">{{ shortLabel(t) }}</span>
                        @if (reason) {
                          <span class="reason">{{ reason }}</span>
                        }
                      </button>
                    }
                  }
                  <div class="eb-menu__sep" role="separator"></div>
                  <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="configure.emit(i)" data-test="modifier-more">
                    <eb-icon name="settings" [size]="12" /> More options…
                  </button>
                </div>
              </ng-template>
            }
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
          @if (spec().kind === 'measure' && item.modifier) {
            <button type="button" class="eb-badge eb-badge--accent modifier" data-test="modifier-badge" (click)="configure.emit(i)" [attr.aria-label]="'Shown as ' + modLabel(item) + '. Change'">
              <eb-icon name="sliders" [size]="10" /> {{ modLabel(item) }}
            </button>
          }
          @if (errors()[i]; as message) {
            <span class="error" data-test="well-error" [id]="listId() + '-error-' + i">{{ message }}</span>
          }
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
  readonly fields = input.required<readonly DesignerField[]>();
  /** Server errors by item index. */
  readonly errors = input<Readonly<Record<number, string>>>({});
  readonly modifierContext = input<ModifierContext>({ dimensions: 0, dateDimensions: 0, dimensionLabel: (n) => n });
  readonly dropped = output<CdkDragDrop<WellSpec['id'], unknown, DragPayload>>();
  readonly changed = output<ItemChange>();
  readonly remove = output<number>();
  readonly move = output<{ from: number; to: number }>();
  /** "More options…" / the modifier badge: the designer opens the "Show value as" dialog for this item. */
  readonly configure = output<number>();

  protected readonly modifierGroups = MODIFIER_GROUPS;
  protected readonly listId = computed(() => `eb-well-${this.spec().id}`);
  private readonly byName = computed(() => new Map(this.fields().map((f) => [f.name, f])));

  protected chipData(index: number): DragPayload {
    return { kind: 'chip', well: this.spec().id, index };
  }

  protected known(item: WellItem): boolean {
    return !item.field || this.byName().has(item.field);
  }

  protected isFormula(item: WellItem): boolean {
    return !!item.field && !!this.byName().get(item.field)?.calculated;
  }

  protected chipLabel(item: WellItem): string {
    return wellItemLabel(item, this.spec().kind, (name) => this.byName().get(name)?.label ?? name);
  }

  protected modLabel(item: WellItem): string {
    return item.modifier ? modifierLabel(item.modifier, this.modifierContext().dimensionLabel) : '';
  }

  protected shortLabel(t: ModifierType): string {
    return modifierShortLabel(t);
  }

  protected aggregations(item: WellItem): QueryAggregation[] {
    return allowedAggregations(item.field ? (this.byName().get(item.field) ?? null) : null);
  }

  protected grains(item: WellItem): TimeGrain[] {
    return item.field ? allowedTimeGrains(this.byName().get(item.field) ?? null) : [];
  }

  /** Numeric unless it counts, or is an aggregate formula / MIN / MAX of something that is not a number. */
  private numeric(item: WellItem): boolean {
    if (!item.field || item.aggregation === 'COUNT' || item.aggregation === 'COUNT_DISTINCT' || item.aggregation === 'SUM' || item.aggregation === 'AVG') return true;
    return this.byName().get(item.field)?.dataType === 'NUMBER';
  }

  protected unavailable(item: WellItem, type: ModifierType): string | null {
    const ctx = this.modifierContext();
    return modifierUnavailable(type, { numeric: this.numeric(item), dimensions: ctx.dimensions, dateDimensions: ctx.dateDimensions });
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

  setModifier(index: number, modifier: WellItem['modifier']): void {
    this.changed.emit({ index, patch: { modifier: modifier ?? null } });
  }

  /** A type from the menu: keeps the options of the current modifier when the type stays the same. */
  pickModifier(index: number, item: WellItem, type: ModifierType): void {
    this.setModifier(index, item.modifier?.type === type ? item.modifier : defaultModifier(type));
  }
}
