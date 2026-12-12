import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { JoinCheck } from '@core/api/knowledge-models';
import { ToastService } from '@core/notify/toast.service';
import { pollJob } from '@features/ai/descriptions/job-poller';
import { IconComponent } from '@shared/components/icon/icon.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, CountPipe } from '@shared/pipes/format.pipes';
import { Subscription } from 'rxjs';

/**
 * Checks a schema's joins against its data: suggested joins get the share of their values found on the other side,
 * and joins the names do not show are suggested. Administrators start it; stewards see the last result.
 */
@Component({
  selector: 'eb-join-check-card',
  imports: [IconComponent, StatusPillComponent, AgoPipe, CountPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="eb-card" aria-labelledby="check-heading">
      <div class="eb-card__header">
        <eb-icon name="check-check" />
        <h2 id="check-heading">Check joins against the data</h2>
      </div>
      <div class="eb-card__body eb-stack">
        <p class="eb-subtle">
          Reads a sample of each suggested join's values and counts how many exist on the other side, then looks for joins the
          column names do not show (text codes, and id columns whose name or meaning points at a table). Only counts leave the
          database; every result waits for a reviewer in the inbox.
        </p>
        @if (latest(); as job) {
          <p class="eb-num" data-test="check-result" aria-live="polite">
            <eb-status-pill [status]="job.status" />
            @if (job.status === 'RUNNING') {
              {{ job.scored | ebCount }} suggestions checked · {{ job.checked | ebCount }} new pairs tried so far
            } @else {
              {{ job.scored | ebCount }} suggestions checked · {{ job.added | ebCount }} new joins suggested
              @if (job.failed) {
                · {{ job.failed | ebCount }} could not be read
              }
              · {{ job.finishedAt ?? job.startedAt | ebAgo }}
            }
          </p>
          @if (job.lastError && job.status !== 'RUNNING') {
            <p class="eb-subtle">{{ job.lastError }}</p>
          }
        }
        @if (canStart()) {
          <div class="eb-row">
            <button type="button" class="eb-btn eb-btn--sm eb-btn--primary" [disabled]="!schemaId() || running()" (click)="start()" data-test="start-check">
              {{ running() ? 'Checking…' : 'Check joins' }}
            </button>
            @if (!schemaId()) {
              <span class="eb-subtle">Choose a schema above first.</span>
            }
          </div>
        }
      </div>
    </section>
  `,
})
export class JoinCheckCardComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly toast = inject(ToastService);
  private readonly destroyRef = inject(DestroyRef);

  readonly schemaId = input<number | null>(null);
  readonly canStart = input(false);
  readonly finished = output<JoinCheck>();

  protected readonly latest = signal<JoinCheck | null>(null);
  protected readonly running = computed(() => this.latest()?.status === 'RUNNING');
  private poll: Subscription | null = null;

  constructor() {
    effect(() => {
      const id = this.schemaId();
      untracked(() => this.load(id));
    });
  }

  private load(schemaId: number | null): void {
    this.poll?.unsubscribe();
    this.latest.set(null);
    if (!schemaId) return;
    this.api
      .joinChecks(schemaId, 1)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (jobs) => {
          this.latest.set(jobs[0] ?? null);
          if (jobs[0]?.status === 'RUNNING') this.follow(jobs[0].id);
        },
        error: () => this.latest.set(null),
      });
  }

  protected start(): void {
    const id = this.schemaId();
    if (!id) return;
    this.api.startJoinCheck(id).subscribe((job) => {
      this.latest.set(job);
      this.follow(job.id);
    });
  }

  private follow(id: number): void {
    this.poll?.unsubscribe();
    this.poll = pollJob((jobId) => this.api.joinCheck(jobId), id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((job) => {
        this.latest.set(job);
        if (job.status !== 'RUNNING') {
          if (job.status === 'SUCCEEDED') {
            this.toast.success(`Joins checked: ${job.added} new ${job.added === 1 ? 'suggestion' : 'suggestions'}, ${job.scored} scored.`);
          }
          this.finished.emit(job);
        }
      });
  }
}
