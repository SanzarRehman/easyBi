import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { AccessApi } from '@core/api/access-api.service';
import { ColumnAction } from '@core/api/models';
import { PickedTable, TablePickerComponent } from '@shared/catalog/table-picker.component';
import { PickedUser, UserPickerComponent } from '@shared/catalog/user-picker.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { of } from 'rxjs';
import { ACTION_LABELS } from '../policies/policy-labels';

/** "What would this user see of this table?" — the access plan from GET /api/access/effective. */
@Component({
  selector: 'eb-effective-access',
  imports: [RouterLink, TablePickerComponent, UserPickerComponent, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './effective-access.component.html',
  styleUrl: './effective-access.component.scss',
})
export class EffectiveAccessComponent {
  private readonly api = inject(AccessApi);
  protected readonly userId = signal<number | null>(null);
  protected readonly user = signal<PickedUser | null>(null);
  protected readonly table = signal<PickedTable | null>(null);
  protected readonly actionLabels = ACTION_LABELS;

  protected readonly plan = rxResource({
    request: () => {
      const userId = this.userId();
      const tableId = this.table()?.id;
      return userId !== null && tableId !== undefined ? { userId, tableId } : null;
    },
    loader: ({ request }) => (request ? this.api.effective(request.userId, request.tableId) : of(null)),
  });

  protected readonly summary = computed(() => {
    const plan = this.plan.value();
    if (!plan) return null;
    const masked = plan.columns.filter((c) => c.action === 'MASK_FULL' || c.action === 'MASK_LAST4').length;
    return {
      visible: plan.columns.length - masked,
      masked,
      hidden: plan.hiddenColumns.length,
      unrestricted: !plan.noRows && !plan.rowFilters.length && !masked && !plan.hiddenColumns.length,
    };
  });

  protected readonly who = computed(() => {
    const u = this.user();
    return u ? u.displayName || u.username : this.userId() !== null ? `user #${this.userId()}` : '';
  });

  protected isMasked(action: ColumnAction | null): boolean {
    return action === 'MASK_FULL' || action === 'MASK_LAST4';
  }
}
