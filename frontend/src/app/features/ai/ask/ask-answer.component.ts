import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { askVisual } from '@shared/ai/ask-draft';
import { ChartComponent } from '@shared/charts/chart.component';
import { VISUAL_LABELS } from '@shared/charts/visual-options';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { AnswerFeedbackComponent } from './answer-feedback.component';
import { AskTurn } from './ask-session.service';

/**
 * One answer of the Ask conversation: an AI-generated report draft with its explanation, assumptions, warnings,
 * a live preview and the actions the user's workspace role allows. Clearly marked as AI-generated.
 */
@Component({
  selector: 'eb-ask-answer',
  imports: [ChartComponent, IconComponent, SpinnerComponent, RouterLink, AnswerFeedbackComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './ask-answer.component.html',
  styleUrl: './ask-answer.component.scss',
})
export class AskAnswerComponent {
  readonly turn = input.required<AskTurn>();
  /** Workspace CONTRIBUTOR or more: may open in the designer and save. */
  readonly canEdit = input(false);
  /** May also build datasets (catalog access): needed to save an answer that proposes one. */
  readonly canBuild = input(false);
  /** The panel was opened from a dashboard editor. */
  readonly canAddToDashboard = input(false);

  readonly open = output<void>();
  readonly save = output<void>();
  readonly addToDashboard = output<void>();
  readonly retry = output<void>();
  /** A clarification option was picked (its index): the question is asked again with that join path. */
  readonly choose = output<number>();

  protected readonly answer = computed(() => this.turn().answer);
  /** Ask asked back: the question and its options instead of a draft. */
  protected readonly clarification = computed(() => {
    const c = this.answer()?.clarification;
    return c?.question && c.options?.length ? c : null;
  });
  /** Options can be chosen once the clarification is stored (it has an id) and not yet answered. */
  protected readonly canChoose = computed(() => {
    const c = this.clarification();
    return !!c && c.id != null && !this.turn().chosen;
  });
  protected readonly visual = computed(() => {
    const a = this.answer();
    return a && !this.clarification() ? askVisual(a) : null;
  });
  protected readonly visualLabel = computed(() => {
    const v = this.visual();
    return v ? VISUAL_LABELS[v.type] : '';
  });
  protected readonly proposed = computed(() => !!this.answer()?.proposedDataset);
  protected readonly ready = computed(() => !!this.answer()?.datasetId);
  protected readonly headingId = computed(() => `ask-answer-${this.turn().id}`);
  /** Saved answers with a query can be rated (not clarifications or in-memory answers). */
  protected readonly rateable = computed(() => {
    const t = this.turn();
    return t.state === 'done' && !!t.conversationId && !!t.messageId && !!t.answer?.query && !this.clarification();
  });
}
