import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { AiErrorView, aiErrorMessage } from '@core/ai/ai-errors';
import { ExplainTarget } from '@core/ai/ai-panel.service';
import { AiApi } from '@core/api/ai-api.service';
import { ExplainRequest, ExplainResponse } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Subscription } from 'rxjs';

export const MAX_EXPLAIN_QUESTION = 500;

/**
 * "Explain": AI insights about a report's or the designer's current result (POST /api/ai/explain): summary,
 * highlights and caveats, plus what was sent to the AI provider. A follow-up question re-explains with focus.
 */
@Component({
  selector: 'eb-explain-panel',
  imports: [IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './explain-panel.component.html',
  styleUrl: './explain-panel.component.scss',
})
export class ExplainPanelComponent {
  private readonly api = inject(AiApi);

  readonly target = input.required<ExplainTarget>();

  protected readonly max = MAX_EXPLAIN_QUESTION;
  protected readonly loading = signal(false);
  protected readonly result = signal<ExplainResponse | null>(null);
  protected readonly error = signal<AiErrorView | null>(null);
  protected readonly asked = signal<string | null>(null);
  protected readonly question = signal('');
  private sub: Subscription | null = null;

  protected readonly sentNote = computed(() => {
    const r = this.result();
    if (!r) return '';
    if (!r.dataSent || r.rowsSent === 0) {
      return 'No result rows were sent to the AI provider: only the report definition, column names and totals it needs.';
    }
    const rows = r.rowsSent === r.rowCount ? `all ${r.rowCount}` : `${r.rowsSent} of ${r.rowCount}`;
    return `${rows} result rows were sent to the AI provider, after your row and column access rules were applied.`;
  });
  protected readonly announcement = computed(() => {
    if (this.loading()) return 'Explaining the result…';
    if (this.error()) return `Could not explain the result. ${this.error()!.message}`;
    return this.result() ? 'Explanation ready.' : '';
  });

  constructor() {
    effect(() => {
      this.target();
      untracked(() => {
        this.asked.set(null);
        this.question.set('');
        this.run(null);
      });
    });
    inject(DestroyRef).onDestroy(() => this.sub?.unsubscribe());
  }

  private request(question: string | null): ExplainRequest {
    const t = this.target();
    const base: ExplainRequest = t.kind === 'report' ? { reportId: t.reportId } : { query: t.query };
    return question ? { ...base, question } : base;
  }

  run(question: string | null): void {
    this.sub?.unsubscribe();
    this.loading.set(true);
    this.error.set(null);
    this.sub = this.api.explain(this.request(question)).subscribe({
      next: (r) => {
        this.loading.set(false);
        this.result.set(r);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.result.set(null);
        this.error.set(aiErrorMessage(e));
      },
    });
  }

  ask(): void {
    const q = this.question().trim().slice(0, this.max);
    if (!q || this.loading()) return;
    this.asked.set(q);
    this.run(q);
  }

  retry(): void {
    this.run(this.asked());
  }
}
