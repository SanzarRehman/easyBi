import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectorCapability, ConnectorType } from '@core/api/connection-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { ConnectorIconComponent } from '../connector-icon.component';
import { CATEGORY_HINTS, groupTypes } from '../connector-meta';

const CAPABILITY_LABELS: Readonly<Record<ConnectorCapability, string>> = {
  LIVE_QUERY: 'Live',
  IMPORT: 'Import',
  REFRESH_SCHEDULE: 'Scheduled refresh',
};

/** "Get data": every connector type as a large tile, grouped by category, with a search. */
@Component({
  selector: 'eb-get-data',
  imports: [RouterLink, IconComponent, PageHeaderComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, ConnectorIconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './get-data.component.html',
  styleUrl: './get-data.component.scss',
})
export class GetDataComponent {
  private readonly api = inject(ConnectionApi);
  private readonly router = inject(Router);

  protected readonly types = rxResource({ loader: () => this.api.types() });
  protected readonly query = signal('');
  protected readonly groups = computed(() => groupTypes(this.types.value() ?? [], this.query()));
  protected readonly hints = CATEGORY_HINTS;
  protected readonly capabilityLabels = CAPABILITY_LABELS;

  choose(type: ConnectorType): void {
    if (!type.available) return;
    void this.router.navigate(['/data/connections/new', type.type]);
  }
}
