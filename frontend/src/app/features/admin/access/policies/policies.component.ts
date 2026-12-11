import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { AccessApi } from '@core/api/access-api.service';
import { Attribute, ColumnPolicy, RowPolicy } from '@core/api/models';
import { ROLE_LABELS } from '@core/auth/roles';
import { ToastService } from '@core/notify/toast.service';
import { PickedTable, TablePickerComponent } from '@shared/catalog/table-picker.component';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe } from '@shared/pipes/format.pipes';
import { Observable, forkJoin, of } from 'rxjs';
import { PolicyDialogComponent, PolicyDialogData, PolicyKind } from './policy-dialog.component';
import { ACTION_LABELS } from './policy-labels';

type AnyPolicy = RowPolicy | ColumnPolicy;

/** Row policies or column policies (route data `kind`), optionally filtered to one table. */
@Component({
  selector: 'eb-policies',
  imports: [RouterLink, TablePickerComponent, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, AgoPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './policies.component.html',
  styleUrl: './policies.component.scss',
})
export class PoliciesComponent {
  private readonly api = inject(AccessApi);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);

  /** From route data. */
  readonly kind = input<PolicyKind>('row');

  protected readonly isRow = computed(() => this.kind() === 'row');
  protected readonly tableFilter = signal<PickedTable | null>(null);
  protected readonly pending = signal<number | null>(null);
  protected readonly roleLabels = ROLE_LABELS;
  protected readonly actionLabels = ACTION_LABELS;

  protected readonly data = rxResource({
    request: () => ({ kind: this.kind(), tableId: this.tableFilter()?.id ?? null }),
    loader: ({ request }) =>
      forkJoin({
        policies: (request.kind === 'row'
          ? this.api.rowPolicies(request.tableId)
          : this.api.columnPolicies(request.tableId)) as Observable<AnyPolicy[]>,
        attributes: request.kind === 'row' ? this.api.attributes() : of<Attribute[]>([]),
      }),
  });

  protected asRow(p: AnyPolicy): RowPolicy {
    return p as RowPolicy;
  }

  protected asColumn(p: AnyPolicy): ColumnPolicy {
    return p as ColumnPolicy;
  }

  open(policy: AnyPolicy | null): void {
    const data: PolicyDialogData = { kind: this.kind(), policy, attributes: this.data.value()?.attributes ?? [] };
    if (this.isRow() && !policy && !data.attributes.length) {
      this.toast.warning('Create a user attribute first: row policies compare a column with a user attribute.');
      return;
    }
    this.dialogs.open<boolean>(PolicyDialogComponent, data, { width: '600px' }).closed.subscribe((saved) => {
      if (saved) {
        this.toast.success(policy ? 'Policy saved.' : 'Policy created.');
        this.data.reload();
      }
    });
  }

  toggle(policy: AnyPolicy, enabled: boolean): void {
    this.pending.set(policy.id);
    const call: Observable<void> = this.isRow()
      ? this.api.setRowPolicyEnabled(policy.id, enabled)
      : this.api.setColumnPolicyEnabled(policy.id, enabled);
    call.subscribe({
      next: () => {
        this.pending.set(null);
        this.toast.success(`Policy ${enabled ? 'enabled' : 'disabled'}.`);
        this.data.reload();
      },
      error: () => {
        this.pending.set(null);
        this.data.reload();
      },
    });
  }

  async remove(policy: AnyPolicy): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: 'Delete policy?',
      message: `The ${this.isRow() ? 'row' : 'column'} policy on ${policy.schema}.${policy.table}.${policy.column} stops applying immediately.`,
      confirmLabel: 'Delete',
      danger: true,
    });
    if (!ok) return;
    const call = this.isRow() ? this.api.deleteRowPolicy(policy.id) : this.api.deleteColumnPolicy(policy.id);
    call.subscribe(() => {
      this.toast.success('Policy deleted.');
      this.data.reload();
    });
  }
}
