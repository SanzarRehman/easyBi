import { ChangeDetectionStrategy, Component, ElementRef, afterRenderEffect, computed, inject, viewChild } from '@angular/core';
import { AiPanelService } from '@core/ai/ai-panel.service';
import { AskConversationComponent } from '@features/ai/ask/ask-conversation.component';
import { ExplainPanelComponent } from '@features/ai/explain/explain-panel.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';

/**
 * The AI side panel of the shell: a labelled complementary region on the right with the Ask conversation or an
 * Explain view. Its content is lazy-loaded (`@defer`), so no AI code is in the main bundle. Escape or the close
 * button closes it and focus returns to the control that opened it; opening moves focus into the panel.
 */
@Component({
  selector: 'eb-ai-panel-host',
  imports: [IconComponent, SpinnerComponent, AskConversationComponent, ExplainPanelComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (state(); as s) {
    <aside #panel id="eb-ai-panel" class="panel" role="complementary" aria-labelledby="eb-ai-panel-title" tabindex="-1" (keydown.escape)="close()">
      <header class="head">
        <eb-icon name="sparkles" />
        <h2 id="eb-ai-panel-title">{{ s.mode === 'ask' ? 'Ask AI' : 'Explain with AI' }}</h2>
        <span class="eb-badge eb-badge--ai">AI</span>
        <span class="eb-spacer"></span>
        <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="close()" aria-label="Close AI panel">
          <eb-icon name="x" [size]="14" />
        </button>
      </header>
      @defer (on immediate) {
        @if (s.mode === 'ask') {
          <eb-ask-conversation [context]="s.context" />
        } @else {
          <eb-explain-panel [target]="s.target" />
        }
      } @loading (minimum 200ms) {
        <div class="loading" role="status"><eb-spinner [size]="16" /> Loading the AI assistant…</div>
      } @error {
        <div class="loading" role="alert">Could not load the AI assistant. Reload the page and try again.</div>
      }
    </aside>
  }`,
  styles: `
    :host {
      display: contents;
    }
    .panel {
      flex: none;
      display: flex;
      flex-direction: column;
      width: min(420px, 100vw);
      min-height: 0;
      background: var(--eb-surface);
      border-left: 1px solid var(--eb-border);
      box-shadow: var(--eb-shadow-2);
      z-index: var(--eb-z-sticky);
      &:focus {
        box-shadow: var(--eb-shadow-2);
        outline: none;
      }
    }
    .head {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      padding: var(--eb-space-2) var(--eb-space-3);
      border-bottom: 1px solid var(--eb-border);
      color: var(--eb-ai);
      h2 {
        font-size: var(--eb-fs-md);
        color: var(--eb-text);
      }
    }
    .loading {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      padding: var(--eb-space-4);
      color: var(--eb-text-2);
    }
    @media (max-width: 900px) {
      .panel {
        position: fixed;
        top: var(--eb-topbar-h);
        right: 0;
        bottom: 0;
        z-index: var(--eb-z-dropdown);
        box-shadow: var(--eb-shadow-3);
      }
    }
  `,
})
export class AiPanelHostComponent {
  private readonly panel = inject(AiPanelService);
  protected readonly state = this.panel.state;
  private readonly element = viewChild<ElementRef<HTMLElement>>('panel');
  /** Changes when a panel opens or switches (not when the Ask context is refreshed). */
  private readonly opened = computed(() => {
    const s = this.state();
    return s ? (s.mode === 'ask' ? 'ask' : `explain-${s.seq}`) : null;
  });
  private focusedFor: string | null = null;

  constructor() {
    afterRenderEffect(() => {
      const key = this.opened();
      const el = this.element()?.nativeElement;
      if (!key) {
        this.focusedFor = null;
        return;
      }
      if (el && key !== this.focusedFor) {
        this.focusedFor = key;
        const target = el.querySelector<HTMLElement>('#ask-question') ?? el;
        target.focus();
      }
    });
  }

  close(): void {
    this.panel.close();
  }
}
