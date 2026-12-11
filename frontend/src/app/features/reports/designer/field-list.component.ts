import { CdkDrag, CdkDragPreview, CdkDropList } from '@angular/cdk/drag-drop';
import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { ApiFieldError, Dataset, DatasetField, FieldDataType } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { IconName } from '@shared/components/icon/icons';
import { WellId, WellSpec } from '@shared/charts/visual-options';
import { DesignerField } from '@shared/query/query-builder';
import { DragPayload } from './well.component';

export interface FieldPick {
  field: DesignerField | null;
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

/** A dataset formula that no longer works (shown, but not usable). */
export interface BrokenFormula {
  name: string;
  label: string;
  message: string;
}

/**
 * Left panel of the designer: the dataset's fields grouped by table, searchable. Drag a field onto a well, or use
 * its “+” button (first suitable well) or its menu (choose the well) — both work with the keyboard.
 * Hidden fields are not listed; masked ones are marked. Formulas (the dataset's and this report's, marked fx) come
 * first; "New formula" adds one to the report, and the report's own can be edited or removed.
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
      @if (formulaRows().length || broken().length || canEdit()) {
        <div class="group" data-test="formula-group">
          <h3 class="group__title"><eb-icon name="formula" [size]="12" /> Formulas</h3>
          <ul role="list">
            @for (f of formulaRows(); track f.name) {
              @let errs = errorsOf(f.name);
              <li class="field" cdkDrag [cdkDragData]="payload(f)" [attr.data-field]="f.name" [class.has-error]="errs.length > 0">
                <span class="ico fx" [title]="f.adHoc ? 'Formula of this report' : 'Formula of the dataset'"><eb-icon name="formula" [size]="14" /></span>
                <span class="label eb-truncate" [title]="f.description || f.label">{{ f.label }}</span>
                @if (f.adHoc) {
                  <span class="eb-badge eb-badge--outline mine" title="Only in this report">report</span>
                }
                <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="pick.emit({ field: f, well: null })" [attr.aria-label]="'Add ' + f.label">
                  <eb-icon name="plus" [size]="14" />
                </button>
                <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [cdkMenuTriggerFor]="fmenu" [attr.aria-label]="'Add ' + f.label + ' to…'">
                  <eb-icon name="more" [size]="14" />
                </button>
                <ng-template #fmenu>
                  <div class="eb-menu" cdkMenu>
                    @for (w of wells(); track w.id) {
                      @if (w.kind === 'measure' || f.calculated !== 'AGGREGATE') {
                        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="pick.emit({ field: f, well: w.id })">Add to {{ w.label }}</button>
                      }
                    }
                    @if (f.adHoc && canEdit()) {
                      <div class="eb-menu__sep" role="separator"></div>
                      <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="editFormula.emit(f.name)"><eb-icon name="edit" [size]="14" /> Edit formula…</button>
                      <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="removeFormula.emit(f.name)"><eb-icon name="trash" [size]="14" /> Remove formula</button>
                    }
                  </div>
                </ng-template>
                <div *cdkDragPreview class="eb-badge preview">{{ f.label }}</div>
              </li>
              @if (errs.length) {
                <li class="formula-error" data-test="field-formula-error">
                  <eb-icon name="x-circle" [size]="11" /> {{ errs[0].message }}
                  @if (f.adHoc && canEdit()) {
                    <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="editFormula.emit(f.name)">Fix</button>
                  }
                </li>
              }
            }
            @for (b of broken(); track b.name) {
              <li class="field broken" [attr.data-field]="b.name" [title]="b.message">
                <span class="ico"><eb-icon name="alert" [size]="14" /></span>
                <span class="label eb-truncate">{{ b.label }}</span>
                <span class="eb-badge eb-badge--warning">does not work</span>
              </li>
            }
          </ul>
          @if (canEdit()) {
            <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm new-formula" (click)="newFormula.emit()" data-test="new-formula">
              <eb-icon name="plus" [size]="14" /> New formula
            </button>
          }
        </div>
      }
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
  /** Usable formulas: the dataset's, then the report's (`adHoc`). */
  readonly formulas = input<readonly DesignerField[]>([]);
  readonly broken = input<readonly BrokenFormula[]>([]);
  /** Server errors of report formulas, by name. */
  readonly formulaErrors = input<Readonly<Record<string, ApiFieldError[]>>>({});
  readonly canEdit = input(false);
  readonly pick = output<FieldPick>();
  readonly newFormula = output<void>();
  readonly editFormula = output<string>();
  readonly removeFormula = output<string>();

  protected readonly query = signal('');
  protected readonly rowCount: DragPayload = { kind: 'field', field: null };
  protected readonly noDrop = () => false;

  protected readonly formulaRows = computed(() => {
    const q = this.query().trim().toLowerCase();
    return this.formulas().filter((f) => !q || f.label.toLowerCase().includes(q) || f.name.toLowerCase().includes(q));
  });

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

  protected errorsOf(name: string): readonly ApiFieldError[] {
    return Object.hasOwn(this.formulaErrors(), name) ? this.formulaErrors()[name] : [];
  }

  protected payload(field: DesignerField): DragPayload {
    return { kind: 'field', field };
  }

  protected icon(type: FieldDataType): IconName {
    return TYPE_ICONS[type] ?? 'text';
  }
}
