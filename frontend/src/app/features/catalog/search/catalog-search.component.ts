import { ConnectionChipComponent } from '@features/data-sources/connection-chip.component';
import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { SearchResult } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { CountPipe } from '@shared/pipes/format.pipes';
import { of } from 'rxjs';
import { DescriptionComponent } from '../description.component';
import { objectTypeIcon, objectTypeLabel } from '../object-type';

const LIMIT = 100;

/** Full catalog search: tables and columns. Matching (plain words, typos) happens on the server. */
@Component({
  selector: 'eb-catalog-search',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, CountPipe, DescriptionComponent, ConnectionChipComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './catalog-search.component.html',
  styleUrl: './catalog-search.component.scss',
})
export class CatalogSearchComponent {
  private readonly api = inject(CatalogApi);
  private readonly router = inject(Router);

  /** Query parameter. */
  readonly q = input<string | undefined>();

  protected readonly query = computed(() => (this.q() ?? '').trim());
  protected readonly result = rxResource({
    request: () => this.query(),
    loader: ({ request }) =>
      request.length >= 2 ? this.api.search(request, LIMIT) : of<SearchResult>({ query: request, tables: [], columns: [] }),
  });
  protected readonly limit = LIMIT;
  protected readonly typeLabel = objectTypeLabel;
  protected readonly typeIcon = objectTypeIcon;

  search(text: string): void {
    const q = text.trim();
    void this.router.navigate([], { queryParams: { q: q || null } });
  }
}
