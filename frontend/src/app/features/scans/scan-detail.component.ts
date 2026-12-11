import { TitleCasePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, numberAttribute, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { CountPipe, DateTimePipe, DurationPipe } from '@shared/pipes/format.pipes';
import { forkJoin } from 'rxjs';

type ChangeFilter = 'ALL' | 'ADDED' | 'CHANGED' | 'REMOVED';

/** One scan: summary and the list of catalog objects it added, changed or removed. */
@Component({
  selector: 'eb-scan-detail',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, StatusPillComponent, CountPipe, DateTimePipe, DurationPipe, TitleCasePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page">
    @if (data.error()) {
      <eb-error-state [error]="data.error()" title="Could not load this scan" (retry)="data.reload()" />
    } @else if (!data.value()) {
      <eb-skeleton [rows]="8" />
    } @else {
      @let job = data.value()!.job;
      <header class="head">
        <h1>{{ job.type === 'FULL' ? 'Full' : 'Incremental' }} scan #{{ job.id }}</h1>
        <eb-status-pill [status]="job.status" />
      </header>
      <dl class="eb-dl summary">
        <dt>Started</dt>
        <dd>{{ job.startedAt | ebDateTime }} by {{ job.triggeredBy }}</dd>
        <dt>Duration</dt>
        <dd>{{ job.startedAt | ebDuration: job.finishedAt }}</dd>
        <dt>Checked</dt>
        <dd class="eb-num">{{ job.schemas | ebCount }} schemas, {{ job.tables | ebCount }} tables, {{ job.columns | ebCount }} columns</dd>
        <dt>Result</dt>
        <dd class="eb-num">{{ job.added | ebCount }} added · {{ job.changed | ebCount }} changed · {{ job.removed | ebCount }} removed · {{ job.unchanged | ebCount }} unchanged</dd>
        @if (job.sourceVersion) {
          <dt>Source</dt>
          <dd>{{ job.sourceVersion }}</dd>
        }
      </dl>
      @if (job.error) {
        <div class="eb-banner eb-banner--danger" role="alert">
          <eb-icon name="alert" />
          <div class="eb-banner__body">{{ job.error }}</div>
        </div>
      }

      <section class="changes" aria-labelledby="changes-heading">
        <div class="changes-head">
          <h2 id="changes-heading">Changes</h2>
          <div class="seg" role="radiogroup" aria-label="Show changes">
            @for (f of filters; track f) {
              <button type="button" role="radio" class="eb-btn eb-btn--sm" [class.eb-btn--primary]="filter() === f" [attr.aria-checked]="filter() === f" (click)="filter.set(f)">
                {{ f === 'ALL' ? 'All' : (f | titlecase) }} <span class="eb-num">{{ counts()[f] }}</span>
              </button>
            }
          </div>
        </div>
        @if (shown().length) {
          <div class="eb-table-wrap boxed">
            <table class="eb-table">
              <thead>
                <tr><th scope="col">Change</th><th scope="col">Object</th><th scope="col">Name</th><th scope="col">When</th></tr>
              </thead>
              <tbody>
                @for (c of shown(); track c.canonicalId + c.changeType) {
                  <tr>
                    <td><eb-status-pill [status]="c.changeType" /></td>
                    <td>{{ c.objectType | titlecase }}</td>
                    <td>
                      @if (c.objectType === 'TABLE' && c.changeType !== 'REMOVED' && c.tableId) {
                        <a class="eb-mono" [routerLink]="['/catalog/tables', c.tableId]">{{ shortName(c.canonicalId) }}</a>
                      } @else if (c.objectType === 'TABLE' && c.changeType !== 'REMOVED') {
                        <a class="eb-mono" [routerLink]="['/catalog/search']" [queryParams]="{ q: lastPart(c.canonicalId) }">{{ shortName(c.canonicalId) }}</a>
                      } @else {
                        <span class="eb-mono">{{ shortName(c.canonicalId) }}</span>
                      }
                    </td>
                    <td>{{ c.occurredAt | ebDateTime }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          @if (data.value()!.changes.length >= 500) {
            <p class="eb-subtle">Showing the first 500 changes.</p>
          }
        } @else {
          <eb-empty-state icon="check" [compact]="true" [title]="filter() === 'ALL' ? 'Nothing changed in this scan' : 'No changes of this kind'" />
        }
      </section>
    }
  </div>`,
  styles: `
    .head {
      display: flex;
      align-items: center;
      gap: var(--eb-space-3);
      margin-bottom: var(--eb-space-4);
    }
    .summary {
      margin-bottom: var(--eb-space-4);
    }
    .changes {
      margin-top: var(--eb-space-6);
    }
    .changes-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--eb-space-3);
      margin-bottom: var(--eb-space-3);
    }
    .seg {
      display: flex;
      gap: var(--eb-space-1);
    }
    .boxed {
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius-lg);
      background: var(--eb-surface);
      max-height: 600px;
    }
  `,
})
export class ScanDetailComponent {
  private readonly api = inject(CatalogApi);
  private readonly breadcrumbs = inject(BreadcrumbService);
  readonly scanId = input.required<number, unknown>({ transform: numberAttribute });

  protected readonly filters: ChangeFilter[] = ['ALL', 'ADDED', 'CHANGED', 'REMOVED'];
  protected readonly filter = signal<ChangeFilter>('ALL');
  protected readonly data = rxResource({
    request: () => this.scanId(),
    loader: ({ request }) => forkJoin({ job: this.api.scan(request), changes: this.api.scanChanges(request, 500) }),
  });
  protected readonly counts = computed(() => {
    const changes = this.data.value()?.changes ?? [];
    return {
      ALL: changes.length,
      ADDED: changes.filter((c) => c.changeType === 'ADDED').length,
      CHANGED: changes.filter((c) => c.changeType === 'CHANGED').length,
      REMOVED: changes.filter((c) => c.changeType === 'REMOVED').length,
    } as Record<ChangeFilter, number>;
  });
  protected readonly shown = computed(() => {
    const f = this.filter();
    const changes = this.data.value()?.changes ?? [];
    return f === 'ALL' ? changes : changes.filter((c) => c.changeType === f);
  });

  constructor() {
    effect(() => {
      const id = this.scanId();
      untracked(() =>
        this.breadcrumbs.set([
          { label: 'Metadata scans', url: '/scans' },
          { label: `Scan #${id}`, url: null },
        ]),
      );
    });
  }

  protected shortName(canonicalId: string): string {
    return canonicalId.split('/').slice(1).join('.');
  }

  protected lastPart(canonicalId: string): string {
    return canonicalId.split('/').at(-1) ?? canonicalId;
  }
}
