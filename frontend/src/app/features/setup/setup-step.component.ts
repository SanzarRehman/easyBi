import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { KnowledgeAiUse } from '@core/api/knowledge-models';
import { SetupStatus, SetupStep } from '@core/api/setup-models';
import { jobPercent } from '@features/ai/descriptions/job-poller';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe } from '@shared/pipes/format.pipes';
import { STATE_META, STEP_META, SetupAction, SetupActionKind, stepActions, stepCounts } from './setup-steps';

/**
 * One step of the setup flow: number (or a check when done), title, state, the sentence on why, its numbers and
 * buttons. The step to work on next is highlighted and its main action is the primary button. Some steps show more:
 * the scan's last run, the description job's progress, and what Ask may read (Review).
 */
@Component({
  selector: 'eb-setup-step',
  imports: [RouterLink, IconComponent, SpinnerComponent, StatusPillComponent, AgoPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './setup-step.component.html',
  styleUrl: './setup-step.component.scss',
})
export class SetupStepComponent {
  readonly step = input.required<SetupStep>();
  readonly index = input.required<number>();
  readonly status = input.required<SetupStatus>();
  readonly isNext = input(false);
  /** The action running now (its button is disabled meanwhile). */
  readonly busy = input<SetupActionKind | null>(null);
  readonly act = output<SetupAction>();
  readonly aiUse = output<KnowledgeAiUse>();

  protected readonly meta = computed(() => STEP_META[this.step().id]);
  protected readonly state = computed(() => STATE_META[this.step().state]);
  protected readonly actions = computed(() => stepActions(this.step(), this.status()));
  protected readonly counts = computed(() => stepCounts(this.step(), this.status()));
  /** Why the main action is disabled, shown under the buttons. */
  protected readonly hint = computed(() => this.actions().find((a) => a.main && a.disabled && a.hint)?.hint ?? null);
  protected readonly jobPercent = jobPercent;

  protected primary(a: SetupAction): boolean {
    return !!a.main && this.isNext() && !a.disabled;
  }
}
