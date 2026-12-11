import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { AccessApi } from '@core/api/access-api.service';
import { CatalogApi } from '@core/api/catalog-api.service';
import { Attribute, COLUMN_ACTIONS, ColumnAction, ColumnPolicy, Role, RowPolicy } from '@core/api/models';
import { errorMessage } from '@core/http/api-error';
import { PickedTable, TablePickerComponent } from '@shared/catalog/table-picker.component';
import { RoleSelectComponent } from '@shared/components/role-select/role-select.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Observable, of } from 'rxjs';
import { ACTION_HELP, ACTION_LABELS } from './policy-labels';

export type PolicyKind = 'row' | 'column';

export interface PolicyDialogData {
  kind: PolicyKind;
  policy: RowPolicy | ColumnPolicy | null;
  attributes: Attribute[];
}

/**
 * Create or edit a row or column policy. On create: pick the table (catalog search), then one of its columns.
 * Table, column and attribute are fixed once created; exempt roles, enabled and description (and the column
 * action) can change.
 */
@Component({
  selector: 'eb-policy-dialog',
  imports: [TablePickerComponent, RoleSelectComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './policy-dialog.component.html',
  styles: `
    .fixed {
      display: grid;
      grid-template-columns: max-content 1fr;
      gap: var(--eb-space-1) var(--eb-space-4);
      margin: 0;
      padding: var(--eb-space-3);
      border-radius: var(--eb-radius);
      background: var(--eb-surface-2);
      dt {
        color: var(--eb-text-3);
      }
      dd {
        margin: 0;
      }
    }
  `,
})
export class PolicyDialogComponent {
  protected readonly data = inject<PolicyDialogData>(DIALOG_DATA);
  protected readonly ref = inject<DialogRef<boolean>>(DialogRef);
  private readonly access = inject(AccessApi);
  private readonly catalog = inject(CatalogApi);

  protected readonly isRow = this.data.kind === 'row';
  protected readonly existing = this.data.policy;
  protected readonly actions = COLUMN_ACTIONS;
  protected readonly actionLabels = ACTION_LABELS;
  protected readonly actionHelp = ACTION_HELP;

  protected readonly table = signal<PickedTable | null>(null);
  protected readonly column = signal<string>('');
  protected readonly attributeId = signal<number | null>(this.data.attributes.length === 1 ? this.data.attributes[0].id : null);
  protected readonly action = signal<ColumnAction>((this.existing as ColumnPolicy | null)?.action ?? 'MASK_FULL');
  protected readonly exemptRoles = signal<Role[]>(this.existing ? [...this.existing.exemptRoles] : ['PLATFORM_ADMIN']);
  protected readonly enabled = signal<boolean>(this.existing?.enabled ?? true);
  protected readonly description = signal<string>(this.existing?.description ?? '');
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);

  protected readonly columns = rxResource({
    request: () => this.table()?.id ?? null,
    loader: ({ request }) => (request === null ? of(null) : this.catalog.table(request)),
  });
  protected readonly columnOptions = computed(() => this.columns.value()?.columns ?? []);
  protected readonly attributeName = computed(() => (this.existing as RowPolicy | null)?.attributeName ?? '');

  onTable(table: PickedTable | null): void {
    this.table.set(table);
    this.column.set('');
  }

  save(): void {
    this.error.set(null);
    const description = this.description().trim() || null;
    let call: Observable<unknown>;
    if (this.existing) {
      const base = {
        tableId: this.existing.tableId,
        column: this.existing.column,
        exemptRoles: this.exemptRoles(),
        enabled: this.enabled(),
        description,
      };
      call = this.isRow
        ? this.access.updateRowPolicy(this.existing.id, { ...base, attributeId: (this.existing as RowPolicy).attributeId }, { silent: true })
        : this.access.updateColumnPolicy(this.existing.id, { ...base, action: this.action() }, { silent: true });
    } else {
      const table = this.table();
      if (!table || !this.column()) {
        this.error.set('Choose a table and one of its columns.');
        return;
      }
      if (this.isRow && this.attributeId() === null) {
        this.error.set('Choose the user attribute that decides which rows a user sees.');
        return;
      }
      const base = { tableId: table.id, column: this.column(), exemptRoles: this.exemptRoles(), enabled: this.enabled(), description };
      call = this.isRow
        ? this.access.createRowPolicy({ ...base, attributeId: this.attributeId()! }, { silent: true })
        : this.access.createColumnPolicy({ ...base, action: this.action() }, { silent: true });
    }
    this.saving.set(true);
    call.subscribe({
      next: () => this.ref.close(true),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
