import { Injectable, inject, signal } from '@angular/core';
import { RelationshipApi } from '@core/api/graph-api.service';
import { AuthService } from '@core/auth/auth.service';
import { CATALOG_READERS } from '@core/auth/roles';

/**
 * Relationships waiting for a review, for the badge next to "Relationships" in the Data section. Loaded on demand
 * (the section panel asks when it shows the link) and refreshed by the review screen after each change.
 */
@Injectable({ providedIn: 'root' })
export class PendingRelationships {
  private readonly api = inject(RelationshipApi);
  private readonly auth = inject(AuthService);
  readonly count = signal(0);
  private loaded = false;

  /** Loads the count once per session; later calls do nothing. */
  ensureLoaded(): void {
    if (this.loaded) return;
    this.loaded = true;
    this.refresh();
  }

  refresh(): void {
    if (!this.auth.hasAnyRole(CATALOG_READERS)) {
      this.count.set(0);
      return;
    }
    this.api.pendingCount().subscribe({ next: (n) => this.count.set(n), error: () => undefined });
  }

  set(count: number): void {
    this.count.set(Math.max(0, count));
  }
}
