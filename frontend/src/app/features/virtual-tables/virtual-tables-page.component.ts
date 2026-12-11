import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthService } from '@core/auth/auth.service';
import { VIRTUAL_TABLE_AUTHORS } from '@core/auth/roles';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { POLICY_WARNING } from './virtual-table-meta';
import { VirtualTableListComponent } from './virtual-table-list.component';

/** /catalog/custom-sql: every custom SQL table the user can read, with a filter; authors create new ones. */
@Component({
  selector: 'eb-virtual-tables-page',
  imports: [RouterLink, IconComponent, PageHeaderComponent, VirtualTableListComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page">
    <eb-page-header title="Custom SQL tables" subtitle="Saved read-only SELECT statements on a live connection, used like tables in datasets. They appear in the catalog under the easybi_virtual schema.">
      <ng-container actions>
        @if (canAuthor()) {
          <a class="eb-btn eb-btn--primary" routerLink="/catalog/custom-sql/new" data-test="vt-new-page"><eb-icon name="plus" [size]="14" /> New custom SQL table</a>
        }
      </ng-container>
    </eb-page-header>
    <div class="eb-banner eb-banner--warning note" role="note">
      <eb-icon name="shield" />
      <div class="eb-banner__body">{{ policyWarning }}</div>
    </div>
    <div class="toolbar">
      <label for="vt-filter" class="eb-visually-hidden">Filter custom SQL tables</label>
      <input id="vt-filter" class="eb-input" type="search" placeholder="Filter by name, description or connection" [value]="filter()" (input)="filter.set($any($event.target).value)" />
    </div>
    <section class="eb-card list" aria-label="Custom SQL tables">
      <eb-virtual-table-list [filter]="filter()" />
    </section>
  </div>`,
  styles: `
    .note,
    .toolbar {
      margin-bottom: var(--eb-space-3);
    }
    .toolbar input {
      max-width: 360px;
    }
    .list {
      padding: var(--eb-space-3);
    }
  `,
})
export class VirtualTablesPageComponent {
  private readonly auth = inject(AuthService);
  protected readonly canAuthor = computed(() => this.auth.hasAnyRole(VIRTUAL_TABLE_AUTHORS));
  protected readonly filter = signal('');
  protected readonly policyWarning = POLICY_WARNING;
}
