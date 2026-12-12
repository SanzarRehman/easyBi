import { ChangeDetectionStrategy, Component, inject, input, linkedSignal, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ConversationApi } from '@core/api/conversation-api.service';
import { FeedbackReason, MessageFeedback } from '@core/api/models';
import { FEEDBACK_REASONS } from '@shared/ai/feedback-reasons';
import { IconComponent } from '@shared/components/icon/icon.component';

/**
 * "Was this right?" under a saved answer: thumbs up or down, and for down what was wrong. Ratings go to the data
 * stewards, who can turn a good answer (or a corrected one) into a verified example Ask learns from.
 */
@Component({
  selector: 'eb-answer-feedback',
  imports: [FormsModule, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="feedback" data-test="answer-feedback">
      @if (rated(); as r) {
        <span class="eb-subtle small" data-test="feedback-thanks">
          {{ r.rating === 'UP' ? 'Thanks: you marked this answer right.' : 'Thanks: the data stewards will look at it.' }}
        </span>
      } @else {
        <span class="eb-subtle small">Was this right?</span>
      }
      <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [attr.aria-pressed]="rated()?.rating === 'UP'" aria-label="Right answer" title="Right answer" [disabled]="busy()" (click)="up()" data-test="feedback-up">
        <eb-icon name="thumbs-up" [size]="14" />
      </button>
      <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [attr.aria-pressed]="rated()?.rating === 'DOWN'" aria-label="Wrong answer" title="Wrong answer" [disabled]="busy()" (click)="down()" data-test="feedback-down">
        <eb-icon name="thumbs-down" [size]="14" />
      </button>
      @if (error()) {
        <span class="error small" role="alert">{{ error() }}</span>
      }
    </div>
    @if (asking()) {
      <form class="why" (ngSubmit)="send()" data-test="feedback-form">
        <div class="eb-field">
          <label [for]="'why-' + messageId()">What was wrong?</label>
          <select [id]="'why-' + messageId()" class="eb-select" name="reason" [(ngModel)]="reason">
            @for (r of reasons; track r.value) {
              <option [ngValue]="r.value">{{ r.label }}</option>
            }
          </select>
        </div>
        <div class="eb-field comment">
          <label [for]="'note-' + messageId()">What should it have been? (optional)</label>
          <input [id]="'note-' + messageId()" class="eb-input" name="comment" maxlength="1000" [(ngModel)]="comment" />
        </div>
        <button type="submit" class="eb-btn eb-btn--sm eb-btn--primary" [disabled]="busy()">Send</button>
        <button type="button" class="eb-btn eb-btn--sm eb-btn--ghost" (click)="asking.set(false)">Cancel</button>
      </form>
    }
  `,
  styles: `
    .feedback {
      display: flex;
      align-items: center;
      gap: var(--eb-space-1);
    }
    .small {
      font-size: var(--eb-fs-sm);
    }
    .error {
      color: var(--eb-danger);
    }
    .why {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      gap: var(--eb-space-2);
      margin-top: var(--eb-space-2);
      .eb-field {
        margin: 0;
      }
      .comment {
        flex: 1 1 220px;
      }
    }
    [aria-pressed='true'] {
      color: var(--eb-accent-text);
      background: var(--eb-accent-subtle);
    }
  `,
})
export class AnswerFeedbackComponent {
  private readonly api = inject(ConversationApi);

  readonly conversationId = input.required<number>();
  readonly messageId = input.required<number>();
  readonly feedback = input<MessageFeedback | null>(null);

  protected readonly rated = linkedSignal(() => this.feedback());
  protected readonly asking = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly reasons = FEEDBACK_REASONS;
  protected reason: FeedbackReason = 'WRONG_DATA';
  protected comment = '';

  protected up(): void {
    if (this.rated()?.rating === 'UP') {
      this.withdraw();
      return;
    }
    this.asking.set(false);
    this.save('UP', null, null);
  }

  protected down(): void {
    if (this.rated()?.rating === 'DOWN') {
      this.withdraw();
      return;
    }
    this.asking.set(true);
  }

  protected send(): void {
    this.save('DOWN', this.reason, this.comment.trim() || null);
  }

  private save(rating: 'UP' | 'DOWN', reason: FeedbackReason | null, comment: string | null): void {
    this.busy.set(true);
    this.error.set(null);
    this.api.rate(this.conversationId(), this.messageId(), rating, reason, comment).subscribe({
      next: (f) => {
        this.busy.set(false);
        this.asking.set(false);
        this.rated.set(f);
      },
      error: () => {
        this.busy.set(false);
        this.error.set('Could not save your rating.');
      },
    });
  }

  private withdraw(): void {
    this.busy.set(true);
    this.error.set(null);
    this.api.unrate(this.conversationId(), this.messageId()).subscribe({
      next: () => {
        this.busy.set(false);
        this.rated.set(null);
      },
      error: () => {
        this.busy.set(false);
        this.error.set('Could not withdraw your rating.');
      },
    });
  }
}
