import { DOCUMENT } from '@angular/common';
import { Injectable, inject, signal } from '@angular/core';
import { MemberRole, QueryDefinition } from '@core/api/models';

/** What the Ask panel knows about the page it was opened from. */
export interface AskContext {
  workspaceId: number;
  /** The user's role in the workspace (decides which actions an answer offers). */
  myRole: MemberRole | null;
  /** Ask over this dataset (the user can widen the question to the whole workspace). */
  datasetId?: number | null;
  datasetName?: string | null;
  /** Dashboard editor only: puts a saved report on the dashboard being edited (unsaved). */
  addToDashboard?: ((reportId: number) => void) | null;
}

export type ExplainTarget =
  | { kind: 'report'; reportId: number; title: string; note?: string | null }
  | { kind: 'query'; query: QueryDefinition; title: string; note?: string | null };

export type AiPanelState =
  | { mode: 'ask'; context: AskContext; owner: object }
  | { mode: 'explain'; target: ExplainTarget; owner: object; seq: number };

/**
 * The one AI side panel of the shell (Ask or Explain). Pages open it through `eb-ai-slot` or directly (dashboard
 * tile menus); the panel closes when the page that opened it goes away. Focus returns to the control that
 * opened it.
 */
@Injectable({ providedIn: 'root' })
export class AiPanelService {
  private readonly document = inject(DOCUMENT);
  private readonly current = signal<AiPanelState | null>(null);
  private returnFocus: HTMLElement | null = null;
  private seq = 0;

  readonly state = this.current.asReadonly();

  openAsk(context: AskContext, owner: object): void {
    this.remember();
    this.current.set({ mode: 'ask', context, owner });
  }

  openExplain(target: ExplainTarget, owner: object): void {
    this.remember();
    this.current.set({ mode: 'explain', target, owner, seq: ++this.seq });
  }

  /** Keeps the Ask context in step with the page (e.g. the designer's dataset), if that page owns the panel. */
  updateAskContext(owner: object, context: AskContext): void {
    const s = this.current();
    if (s?.mode === 'ask' && s.owner === owner) this.current.set({ ...s, context });
  }

  isOpen(mode: AiPanelState['mode'], owner: object): boolean {
    const s = this.current();
    return !!s && s.mode === mode && s.owner === owner;
  }

  close(): void {
    if (!this.current()) return;
    this.current.set(null);
    const target = this.returnFocus;
    this.returnFocus = null;
    if (target?.isConnected) setTimeout(() => target.focus());
  }

  /** The owner is going away: close its panel without moving focus. */
  release(owner: object): void {
    if (this.current()?.owner === owner) {
      this.current.set(null);
      this.returnFocus = null;
    }
  }

  private remember(): void {
    if (this.current()) return; // switching panels keeps the original opener
    const active = this.document.activeElement;
    this.returnFocus = active instanceof HTMLElement && active !== this.document.body ? active : null;
  }
}
