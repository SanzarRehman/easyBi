import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { MetadataIoApi } from '@core/api/metadata-io-api.service';
import { ImportJob } from '@core/api/metadata-io-models';
import { ApiError } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { BytesPipe, DateTimePipe, DurationPipe } from '@shared/pipes/format.pipes';
import { ARTIFACT_META, countsSentence, nothingToChange } from '../metadata-meta';
import { PlanTableComponent } from '../plan/plan-table.component';

/** The options of a job as "Approve on import: yes · Skip rows with errors: no". */
export function optionsText(options: ImportJob['options']): string {
  const labels: Record<string, string> = { asApproved: 'Approve on import', includeMembers: 'Members', skipErrors: 'Skip rows with errors' };
  const parts = Object.entries(options ?? {}).map(([k, v]) => `${labels[k] ?? k}: ${v === true ? 'yes' : v === false ? 'no' : String(v)}`);
  return parts.length ? parts.join(' · ') : '—';
}

/** One import (/metadata/history/:id): what, who, when, options, the outcome and the stored plan. */
@Component({
  selector: 'eb-import-job',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, StatusPillComponent, BytesPipe, DateTimePipe, DurationPipe, PlanTableComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<a class="back" routerLink="../" [queryParams]="{}"><eb-icon name="arrow-left" [size]="14" /> Import history</a>
    @if (job.error(); as e) {
      @if (isNotFound(e)) {
        <eb-empty-state icon="history" title="Import not found" message="It does not exist, or it is someone else's import." />
      } @else {
        <eb-error-state [error]="e" title="Could not load this import" (retry)="job.reload()" />
      }
    } @else if (!job.value()) {
      <eb-skeleton [rows]="8" />
    } @else {
      @let j = job.value()!;
      <section class="eb-card summary" aria-labelledby="job-title">
        <header class="eb-card__header">
          <eb-icon [name]="meta[j.artifact].icon" />
          <h2 id="job-title">{{ meta[j.artifact].label }} · {{ j.mode === 'APPLY' ? 'Apply' : 'Dry run' }}</h2>
          <eb-status-pill [status]="j.status" />
          @if (j.applied) {
            <span class="eb-badge eb-badge--accent" data-test="job-applied">Applied</span>
          }
        </header>
        <div class="eb-card__body">
          @if (j.error) {
            <div class="eb-banner eb-banner--danger" role="alert" data-test="job-error"><eb-icon name="alert" /><div class="eb-banner__body">{{ j.error }}</div></div>
          } @else if (nothing()) {
            <div class="eb-banner eb-banner--success" role="status"><eb-icon name="check-circle" /><div class="eb-banner__body">Nothing to change: every row matched.</div></div>
          }
          <dl class="eb-dl">
            <dt>File</dt>
            <dd>{{ j.fileName ?? '—' }} <span class="eb-subtle">· {{ j.format }} · {{ j.fileSize | ebBytes }}</span></dd>
            <dt>Rows</dt>
            <dd>{{ sentence(j.counts, j.applied) }}</dd>
            <dt>Options</dt>
            <dd>{{ options() }}</dd>
            <dt>By</dt>
            <dd>{{ j.username }}</dd>
            <dt>Started</dt>
            <dd>{{ j.startedAt | ebDateTime }} <span class="eb-subtle">· took {{ j.startedAt | ebDuration: j.finishedAt }}</span></dd>
            @if (j.fileSha256) {
              <dt>SHA-256</dt>
              <dd class="eb-mono sha">{{ j.fileSha256 }}</dd>
            }
          </dl>
        </div>
      </section>
      <h2 class="plan-title">Plan</h2>
      <eb-plan-table [rows]="j.plan" [counts]="j.counts" idPrefix="job" />
    }`,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-4);
    }
    .back {
      display: inline-flex;
      align-items: center;
      gap: var(--eb-space-1);
      align-self: flex-start;
    }
    .summary h2 {
      flex: 1;
      margin: 0;
    }
    .sha {
      overflow-wrap: anywhere;
      font-size: var(--eb-fs-xs);
    }
    .plan-title {
      margin: 0;
      font-size: var(--eb-fs-md);
    }
  `,
})
export class ImportJobComponent {
  private readonly api = inject(MetadataIoApi);
  private readonly breadcrumbs = inject(BreadcrumbService);

  readonly id = input.required<number, unknown>({ transform: (v: unknown) => Number(v) });

  protected readonly meta = ARTIFACT_META;
  protected readonly sentence = countsSentence;
  protected readonly job = rxResource({ request: () => this.id(), loader: ({ request }) => this.api.importJob(request) });
  protected readonly options = computed(() => optionsText(this.job.value()?.options ?? null));
  protected readonly nothing = computed(() => nothingToChange(this.job.value()?.counts));

  constructor() {
    effect(() => {
      const j = this.job.value();
      untracked(() =>
        this.breadcrumbs.set([
          { label: 'Import & export', url: '/metadata' },
          { label: 'History', url: '/metadata/history' },
          { label: j ? `${j.fileName ?? 'Import'} (#${j.id})` : 'Import', url: null },
        ]),
      );
    });
  }

  protected isNotFound(e: unknown): boolean {
    return e instanceof ApiError && e.status === 404;
  }
}
