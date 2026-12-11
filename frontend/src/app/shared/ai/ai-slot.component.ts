import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, untracked } from '@angular/core';
import { AiPanelService, AskContext, ExplainTarget } from '@core/ai/ai-panel.service';
import { AiStatusService } from '@core/ai/ai-status.service';
import { IconComponent } from '../components/icon/icon.component';

/**
 * The AI entry points of a page: "Explain" (when the page gives an `explain` target) and "Ask AI" (when it gives
 * an `ask` context). Renders nothing unless GET /api/ai/status enables the matching feature for this user. Both
 * open the shell's AI side panel (`eb-ai-panel-host`), whose content is lazy-loaded.
 */
@Component({
  selector: 'eb-ai-slot',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (showExplain()) {
      <button type="button" class="eb-btn eb-btn--sm ai-btn" data-test="ai-explain" [attr.aria-expanded]="explainOpen()" aria-controls="eb-ai-panel" (click)="toggleExplain()">
        <eb-icon name="sparkles" [size]="14" /> Explain
      </button>
    }
    @if (showAsk()) {
      <button type="button" class="eb-btn eb-btn--sm ai-btn" data-test="ai-ask" [attr.aria-expanded]="askOpen()" aria-controls="eb-ai-panel" (click)="toggleAsk()">
        <eb-icon name="sparkles" [size]="14" /> Ask AI
      </button>
    }`,
  styles: `
    :host {
      display: contents;
    }
    .ai-btn {
      color: var(--eb-ai);
      border-color: var(--eb-ai-border);
    }
  `,
})
export class AiSlotComponent {
  private readonly ai = inject(AiStatusService);
  private readonly panel = inject(AiPanelService);

  readonly ask = input<AskContext | null>(null);
  readonly explain = input<ExplainTarget | null>(null);

  protected readonly showAsk = computed(() => this.ai.canAsk() && !!this.ask());
  protected readonly showExplain = computed(() => this.ai.canExplain() && !!this.explain());
  protected readonly askOpen = computed(() => {
    this.panel.state();
    return this.panel.isOpen('ask', this);
  });
  protected readonly explainOpen = computed(() => {
    this.panel.state();
    return this.panel.isOpen('explain', this);
  });

  constructor() {
    effect(() => {
      const context = this.ask();
      untracked(() => {
        if (context) this.panel.updateAskContext(this, context);
        else if (this.panel.isOpen('ask', this)) this.panel.close();
      });
    });
    inject(DestroyRef).onDestroy(() => this.panel.release(this));
  }

  toggleAsk(): void {
    const context = this.ask();
    if (this.askOpen() || !context) this.panel.close();
    else this.panel.openAsk(context, this);
  }

  toggleExplain(): void {
    const target = this.explain();
    if (this.explainOpen() || !target) this.panel.close();
    else this.panel.openExplain(target, this);
  }
}
