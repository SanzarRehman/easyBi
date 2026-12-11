import { CdkDrag, CdkDragPreview, CdkDropList } from '@angular/cdk/drag-drop';
import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { Dataset, DatasetField, FieldDataType } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { IconName } from '@shared/components/icon/icons';
import { WellId, WellSpec } from '@shared/charts/visual-options';
import { DragPayload } from './well.component';

export interface FieldPick {
  field: DatasetField | null;
  /** null = the first suitable well. */
  well: WellId | null;
}

interface FieldGroup {
  alias: string;
  title: string;
  fields: DatasetField[];
}

const TYPE_ICONS: Record<FieldDataType, IconName> = {
  NUMBER: 'hash',
  DATE: 'calendar',
  TIMESTAMP: 'calendar',
  BOOLEAN: 'check',
  TEXT: 'text',
};

/**
 * Left panel of the designer: the dataset's fields grouped by table, searchable. Drag a field onto a well, or use
 * its “+” button (first suitable well) or its menu (choose the well) — both work with the keyboard.
 * Hidden fields are not listed; masked ones are marked.
 */
@Component({
  selector: 'eb-field-list',
  imports: [CdkDropList, CdkDrag, CdkDragPreview, CdkMenu, CdkMenuItem, CdkMenuTrigger, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="search">
      <label for="eb-field-search" class="eb-visually-hidden">Search fields</label>
      <input id="eb-field-search" class="eb-input eb-input--sm" type="search" placeholder="Search fields" [value]="query()" (input)="query.set($any($event.target).value)" />
    </div>
    <div class="groups" cdkDropList cdkDropListSortingDisabled [cdkDropListEnterPredicate]="noDrop" id="eb-field-list" aria-label="Dataset fields">
      <div class="group">
        <ul role="list">
          <li class="field" cdkDrag [cdkDragData]="rowCount" data-test="field-row-count">
            <span class="ico"><eb-icon name="sigma" [size]="14" /></span>
            <span class="label">Row count</span>
            <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="pick.emit({ field: null, well: null })" aria-label="Add Row count">
              <eb-icon name="plus" [size]="14" />
            </button>
          </li>
        </ul>
      </div>
      @for (g of groups(); track g.alias) {
        <div class="group">
          <h3 class="group__title eb-truncate" [title]="g.title"><eb-icon name="table" [size]="12" /> {{ g.title }}</h3>
          <ul role="list">
            @for (f of g.fields; track f.name) {
              <li class="field" cdkDrag [cdkDragData]="payload(f)" [attr.data-field]="f.name">
                <span class="ico" [class.measure]="f.role === 'MEASURE'"><eb-icon [name]="icon(f.dataType)" [size]="14" /></span>
                <span class="label eb-truncate" [title]="f.description || f.label">{{ f.label }}</span>
                @if (f.access === 'MASKED') {
                  <eb-icon class="masked" name="mask" [size]="12" label="Masked field" />
                }
                <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="pick.emit({ field: f, well: null })" [attr.aria-label]="'Add ' + f.label">
                  <eb-icon name="plus" [size]="14" />
                </button>
                <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [cdkMenuTriggerFor]="menu" [attr.aria-label]="'Add ' + f.label + ' to…'">
                  <eb-icon name="more" [size]="14" />
                </button>
                <ng-template #menu>
                  <div class="eb-menu" cdkMenu>
                    @for (w of wells(); track w.id) {
                      <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="pick.emit({ field: f, well: w.id })">Add to {{ w.label }}</button>
                    }
                  </div>
                </ng-template>
                <div *cdkDragPreview class="eb-badge preview">{{ f.label }}</div>
              </li>
            }
          </ul>
        </div>
      } @empty {
        <p class="eb-muted none">No fields match “{{ query() }}”.</p>
      }
    </div>`,
  styleUrl: './field-list.component.scss',
})
export class FieldListComponent {
  readonly dataset = input.required<Dataset>();
  readonly wells = input.required<readonly WellSpec[]>();
  readonly pick = output<FieldPick>();

  protected readonly query = signal('');
  protected readonly rowCount: DragPayload = { kind: 'field', field: null };
  protected readonly noDrop = () => false;

  protected readonly groups = computed<FieldGroup[]>(() => {
    const ds = this.dataset();
    const q = this.query().trim().toLowerCase();
    const titles = new Map(ds.tables.map((t) => [t.alias, `${t.table}${t.alias !== t.table ? ` (${t.alias})` : ''}`]));
    const order = ds.tables.map((t) => t.alias);
    const groups = new Map<string, DatasetField[]>();
    for (const f of ds.fields) {
      if (f.access === 'HIDDEN') continue;
      if (q && !f.label.toLowerCase().includes(q) && !f.name.toLowerCase().includes(q)) continue;
      groups.set(f.tableAlias, [...(groups.get(f.tableAlias) ?? []), f]);
    }
    return [...groups.entries()]
      .sort(([a], [b]) => order.indexOf(a) - order.indexOf(b))
      .map(([alias, fields]) => ({ alias, title: titles.get(alias) ?? alias, fields }));
  });

  protected payload(field: DatasetField): DragPayload {
    return { kind: 'field', field };
  }

  protected icon(type: FieldDataType): IconName {
    return TYPE_ICONS[type] ?? 'text';
  }
}
