import { ChangeDetectionStrategy, Component, DestroyRef, effect, inject, input, output, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ImportRun } from '@core/api/connection-models';
import { errorMessage } from '@core/http/api-error';
import { SchemaCache } from '@features/catalog/schema-cache.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { CountPipe } from '@shared/pipes/format.pipes';
import { Subscription } from 'rxjs';
import { formatMillis } from '../connector-meta';
import { pollRun } from './import-state';

/**
 * Follows an import run (202 answer) until it SUCCEEDED or FAILED and shows the outcome: rows loaded, time taken and
 * a link to the new table in the catalog. Announced politely to screen readers.
 */
@Component({
  selector: 'eb-run-progress',
  imports: [RouterLink, IconComponent, SpinnerComponent, CountPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="run" role="status" aria-live="polite" [attr.data-status]="current()?.status">
    @if (current(); as run) {
      @switch (run.status) {
        @case ('RUNNING') {
          <div class="eb-banner">
            <eb-spinner [size]="16" />
            <div class="eb-banner__body">
              <div class="eb-banner__title">Loading “{{ run.tableName }}”…</div>
              <div>Rows are being read and loaded into the data store. You can leave this page; the load keeps going.</div>
            </div>
          </div>
        }
        @case ('SUCCEEDED') {
          <div class="eb-banner eb-banner--success">
            <eb-icon name="check-circle" />
            <div class="eb-banner__body">
              <div class="eb-banner__title">Loaded {{ run.rowsLoaded | ebCount }} {{ run.rowsLoaded === 1 ? 'row' : 'rows' }} into “{{ run.tableName }}”</div>
              <div>Took {{ millis(run.millis) }}. The table is in the catalog and ready for datasets.</div>
              <div class="links">
                @if (catalogTableId(); as tableId) {
                  <a class="eb-btn eb-btn--sm eb-btn--primary" [routerLink]="['/catalog/tables', tableId]"><eb-icon name="table" [size]="14" /> Open in catalog</a>
                } @else {
                  <a class="eb-btn eb-btn--sm eb-btn--primary" routerLink="/catalog" [queryParams]="{ connectionId: connectionId() }"><eb-icon name="database" [size]="14" /> Open the catalog</a>
                }
                <a class="eb-btn eb-btn--sm" [routerLink]="['/data/connections', connectionId()]" [queryParams]="{ tab: 'tables' }"><eb-icon name="server" [size]="14" /> Imported tables</a>
              </div>
            </div>
          </div>
        }
        @case ('FAILED') {
          <div class="eb-banner eb-banner--danger" role="alert">
            <eb-icon name="alert" />
            <div class="eb-banner__body">
              <div class="eb-banner__title">The load of “{{ run.tableName }}” failed</div>
              <div>{{ run.error || 'The load failed.' }} Nothing was changed.</div>
              <div class="links">
                <button type="button" class="eb-btn eb-btn--sm" (click)="retry.emit()"><eb-icon name="refresh" [size]="14" /> Change settings and try again</button>
              </div>
            </div>
          </div>
        }
      }
    }
    @if (lost(); as message) {
      <div class="eb-banner eb-banner--warning">
        <eb-icon name="alert" />
        <div class="eb-banner__body">Lost track of the load: {{ message }} Check the run history of the connection.</div>
      </div>
    }
  </div>`,
  styles: `
    .links {
      display: flex;
      flex-wrap: wrap;
      gap: var(--eb-space-2);
      margin-top: var(--eb-space-2);
    }
  `,
})
export class RunProgressComponent {
  private readonly api = inject(ConnectionApi);
  private readonly schemaCache = inject(SchemaCache);

  readonly connectionId = input.required<number>();
  readonly run = input.required<ImportRun>();
  readonly finished = output<ImportRun>();
  readonly retry = output<void>();

  protected readonly current = signal<ImportRun | null>(null);
  protected readonly catalogTableId = signal<number | null>(null);
  protected readonly lost = signal<string | null>(null);
  protected readonly millis = formatMillis;
  private poll: Subscription | null = null;

  constructor() {
    effect(() => {
      const run = this.run();
      untracked(() => this.follow(run));
    });
    inject(DestroyRef).onDestroy(() => this.poll?.unsubscribe());
  }

  private follow(run: ImportRun): void {
    this.poll?.unsubscribe();
    this.current.set(run);
    this.lost.set(null);
    this.catalogTableId.set(null);
    if (run.status !== 'RUNNING') {
      this.done(run);
      return;
    }
    const connectionId = this.connectionId();
    this.poll = pollRun(() => this.api.run(connectionId, run.id)).subscribe({
      next: (latest) => {
        this.current.set(latest);
        if (latest.status !== 'RUNNING') this.done(latest);
      },
      error: (e: unknown) => this.lost.set(errorMessage(e)),
    });
  }

  private done(run: ImportRun): void {
    this.finished.emit(run);
    if (run.status !== 'SUCCEEDED') return;
    this.schemaCache.invalidate();
    this.api.table(this.connectionId(), run.tableName).subscribe({
      next: (table) => this.catalogTableId.set(table.catalogTableId),
      error: () => undefined, // the catalog link falls back to the connection's catalog view
    });
  }
}
