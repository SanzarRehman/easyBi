import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { AnswerFeedback, FeedbackStatus } from '@core/api/knowledge-models';
import { FeedbackRating } from '@core/api/models';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { reasonLabel } from '@shared/ai/feedback-reasons';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { answerSource, parseQuery, querySummary, queryText } from './learning';

interface Draft {
  id: number;
  question: string;
  query: string;
  note: string;
  error: string | null;
}

const PAGE_SIZE = 20;

/**
 * Ratings of Ask's answers, wrong ones first. A steward marks one reviewed, or saves the answer as a verified
 * example (a wrong one only with its corrected query), which Ask then shows its model for similar questions.
 */
@Component({
  selector: 'eb-feedback-panel',
  imports: [FormsModule, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './feedback-panel.component.html',
  styleUrl: './feedback-panel.component.scss',
})
export class FeedbackPanelComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly toast = inject(ToastService);

  protected readonly status = signal<FeedbackStatus | null>('NEW');
  protected readonly rating = signal<FeedbackRating | null>(null);
  protected readonly page = signal(0);
  protected readonly feedback = rxResource({
    request: () => ({ status: this.status(), rating: this.rating(), page: this.page() }),
    loader: ({ request }) => this.api.feedback({ ...request, size: PAGE_SIZE }),
  });
  protected readonly busy = signal<number | null>(null);
  protected readonly draft = signal<Draft | null>(null);
  protected readonly pageSize = PAGE_SIZE;

  protected readonly reasonLabel = reasonLabel;
  protected readonly source = answerSource;
  protected readonly summary = querySummary;
  protected readonly queryText = queryText;

  protected setStatus(value: string): void {
    this.status.set(value === 'NEW' || value === 'REVIEWED' ? value : null);
    this.page.set(0);
  }

  protected setRating(value: string): void {
    this.rating.set(value === 'UP' || value === 'DOWN' ? value : null);
    this.page.set(0);
  }

  protected review(f: AnswerFeedback): void {
    this.busy.set(f.id);
    this.api.reviewFeedback(f.id).subscribe({
      next: () => {
        this.busy.set(null);
        this.feedback.reload();
      },
      error: () => this.busy.set(null),
    });
  }

  protected startExample(f: AnswerFeedback): void {
    this.draft.set({ id: f.id, question: f.question, query: queryText(f.answer.query), note: '', error: null });
  }

  protected editDraft(patch: Partial<Draft>): void {
    this.draft.update((d) => (d ? { ...d, ...patch } : d));
  }

  protected saveExample(f: AnswerFeedback): void {
    const d = this.draft();
    if (!d) return;
    const parsed = parseQuery(d.query);
    if ('error' in parsed) {
      this.editDraft({ error: parsed.error });
      return;
    }
    const changed = JSON.stringify(parsed.query) !== JSON.stringify(JSON.parse(queryText(f.answer.query)));
    if (f.rating === 'DOWN' && !changed) {
      this.editDraft({ error: 'The user said this answer was wrong: correct the query before saving it as an example.' });
      return;
    }
    this.busy.set(f.id);
    this.api
      .promoteFeedback(f.id, {
        question: d.question.trim() && d.question.trim() !== f.question ? d.question.trim() : null,
        query: changed ? parsed.query : null,
        note: d.note.trim() || null,
      })
      .subscribe({
        next: (saved) => {
          this.busy.set(null);
          this.draft.set(null);
          this.toast.success(`Saved as verified example #${saved.exampleId}. Ask shows it for similar questions.`);
          this.feedback.reload();
        },
        error: (err: unknown) => {
          this.busy.set(null);
          this.editDraft({ error: errorMessage(err) });
        },
      });
  }

  protected go(page: number): void {
    this.page.set(Math.max(0, page));
  }
}
