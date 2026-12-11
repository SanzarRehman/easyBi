import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { GraphApi } from '@core/api/graph-api.service';
import { JoinPathResult } from '@core/api/graph-models';
import { AuthService } from '@core/auth/auth.service';
import { RELATIONSHIP_REVIEWERS } from '@core/graph/graph-roles';
import { ApiError, errorMessage } from '@core/http/api-error';
import { PickedTable, TablePickerComponent } from '@shared/catalog/table-picker.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { catchError, map, of } from 'rxjs';
import { JoinChainComponent } from './join-chain.component';

type Outcome = { kind: 'result'; result: JoinPathResult } | { kind: 'error'; message: string; notFound: boolean };

/**
 * Join path finder: two tables, optionally through pending relationships; shows the shortest chain of joins with
 * columns and cardinality, and the alternatives when several paths are equally short.
 */
@Component({
  selector: 'eb-join-path',
  imports: [RouterLink, TablePickerComponent, IconComponent, EmptyStateComponent, SpinnerComponent, JoinChainComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<section class="finder" aria-labelledby="join-heading">
    <h2 id="join-heading" class="eb-visually-hidden">Find a join path</h2>
    <form class="pick eb-card" (submit)="$event.preventDefault(); find()">
      <div class="eb-field">
        <label for="jp-from">From table</label>
        <eb-table-picker inputId="jp-from" [value]="from()" (valueChange)="from.set($event)" />
      </div>
      <span class="to" aria-hidden="true"><eb-icon name="arrow-right" [size]="16" /></span>
      <div class="eb-field">
        <label for="jp-to">To table</label>
        <eb-table-picker inputId="jp-to" [value]="to()" (valueChange)="to.set($event)" />
      </div>
      <label class="pending">
        <input type="checkbox" class="eb-check" [checked]="includePending()" (change)="includePending.set($any($event.target).checked)" data-test="jp-pending" />
        Include pending relationships
      </label>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="!from() || !to() || loading()" data-test="jp-find">
        @if (loading()) {
          <eb-spinner [size]="12" />
        } @else {
          <eb-icon name="route" [size]="14" />
        }
        Find path
      </button>
    </form>

    <div aria-live="polite" class="out">
      @if (outcome(); as o) {
        @if (o.kind === 'error') {
          @if (o.notFound) {
            <eb-empty-state icon="table" [compact]="true" title="Table not found" [message]="o.message" />
          } @else {
            <div class="eb-banner eb-banner--danger" role="alert" data-test="jp-error">
              <eb-icon name="alert" />
              <div class="eb-banner__body">{{ o.message }}</div>
            </div>
          }
        } @else {
          @let r = o.result;
          @if (!r.found || !r.path) {
            <eb-empty-state
              icon="route"
              [compact]="true"
              title="No join path between these tables"
              [message]="r.includesPending ? 'Not even through pending relationships (up to 8 joins). Define the join by hand if the tables are related.' : 'Not through verified relationships. Try including pending ones, or define the join by hand.'"
              data-test="jp-none"
            >
              @if (!r.includesPending) {
                <button type="button" class="eb-btn eb-btn--sm" (click)="includePending.set(true); find()">Include pending</button>
              }
              @if (isReviewer()) {
                <a class="eb-btn eb-btn--sm" routerLink="/catalog/relationships" [queryParams]="{ state: 'ALL', tableId: r.fromTableId }">Relationships of the first table</a>
              }
            </eb-empty-state>
          } @else {
            <div class="result" data-test="jp-result">
              <p class="summary">
                <strong>{{ r.path.hops.length }} {{ r.path.hops.length === 1 ? 'join' : 'joins' }}</strong>
                @if (r.path.verified) {
                  <span class="eb-badge eb-badge--success"><eb-icon name="check" [size]="10" /> All verified</span>
                } @else {
                  <span class="eb-badge eb-badge--warning"><eb-icon name="alert" [size]="10" /> Uses unverified relationships</span>
                }
              </p>
              <eb-join-chain [path]="r.path" />
              @if (r.ambiguous) {
                <div class="eb-banner eb-banner--warning alt" data-test="jp-ambiguous">
                  <eb-icon name="info" />
                  <div class="eb-banner__body">
                    <div class="eb-banner__title">Other paths are just as short</div>
                    <div>Check that this is the join you mean. A dataset should use the one that matches the business meaning.</div>
                  </div>
                </div>
                <ol class="alternatives" role="list" aria-label="Alternative join paths">
                  @for (alt of r.alternatives; track $index) {
                    <li><eb-join-chain [path]="alt" /></li>
                  }
                </ol>
              }
              @if (r.source === 'POSTGRES') {
                <p class="eb-subtle note" data-test="jp-source">Found from the catalog while the graph service is offline.</p>
              }
            </div>
          }
        }
      }
    </div>
  </section>`,
  styles: `
    .pick {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      gap: var(--eb-space-3);
      padding: var(--eb-space-3);
      .eb-field {
        flex: 1;
        min-width: 220px;
      }
    }
    .to {
      padding-bottom: var(--eb-space-2);
      color: var(--eb-text-3);
    }
    .pending {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      height: var(--eb-control-h);
    }
    .out {
      margin-top: var(--eb-space-4);
    }
    .summary {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      margin: 0 0 var(--eb-space-3);
    }
    .alt {
      margin-top: var(--eb-space-4);
    }
    .alternatives {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-3);
      margin: var(--eb-space-3) 0 0;
      padding: 0;
      list-style: none;
    }
    .note {
      margin-top: var(--eb-space-3);
      font-size: var(--eb-fs-sm);
    }
  `,
})
export class JoinPathComponent {
  private readonly api = inject(GraphApi);
  private readonly catalog = inject(CatalogApi);
  private readonly auth = inject(AuthService);

  /** Optional table ids to start with (query parameters of the graph page). */
  readonly fromId = input<number | null>(null);
  readonly toId = input<number | null>(null);

  protected readonly from = signal<PickedTable | null>(null);
  protected readonly to = signal<PickedTable | null>(null);
  protected readonly includePending = signal(false);
  protected readonly loading = signal(false);
  protected readonly outcome = signal<Outcome | null>(null);
  protected readonly isReviewer = computed(() => this.auth.hasAnyRole(RELATIONSHIP_REVIEWERS));

  constructor() {
    effect(() => {
      const from = this.fromId();
      const to = this.toId();
      untracked(() => {
        if (from) this.preset(from, this.from);
        if (to) this.preset(to, this.to);
      });
    });
    // A new pair of tables clears the old answer.
    effect(() => {
      this.from();
      this.to();
      untracked(() => this.outcome.set(null));
    });
  }

  private preset(id: number, target: typeof this.from): void {
    this.catalog
      .table(id)
      .pipe(
        map((d) => ({ id: d.table.id, schema: d.table.schema, name: d.table.name }) as PickedTable),
        catchError(() => of(null)),
      )
      .subscribe((t) => {
        if (t) target.set(t);
      });
  }

  find(): void {
    const from = this.from();
    const to = this.to();
    if (!from || !to) return;
    if (from.id === to.id) {
      this.outcome.set({ kind: 'error', message: 'Choose two different tables.', notFound: false });
      return;
    }
    this.loading.set(true);
    this.api.joinPath(from.id, to.id, this.includePending()).subscribe({
      next: (result) => {
        this.loading.set(false);
        this.outcome.set({ kind: 'result', result });
      },
      error: (e: unknown) => {
        this.loading.set(false);
        const notFound = e instanceof ApiError && e.isNotFound;
        this.outcome.set({ kind: 'error', message: notFound ? 'One of the tables is no longer in the catalog.' : errorMessage(e), notFound });
      },
    });
  }
}
