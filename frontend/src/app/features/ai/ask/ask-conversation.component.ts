import { ChangeDetectionStrategy, Component, ElementRef, afterNextRender, computed, effect, inject, input, signal, untracked, viewChild } from '@angular/core';
import { AskContext } from '@core/ai/ai-panel.service';
import { AuthService } from '@core/auth/auth.service';
import { canBuildDatasets, isContributor } from '@features/datasets/dataset-permissions';
import { IconComponent } from '@shared/components/icon/icon.component';
import { AskActions } from './ask-actions.service';
import { AskAnswerComponent, clarifiedQuestion } from './ask-answer.component';
import { AskSession, AskTurn, MAX_QUESTION } from './ask-session.service';

const EXAMPLES = ['How many tasks were created per month this year?', 'Which processes have the most open tasks?', 'Average duration by process'];

/**
 * The Ask conversation: a question box and this session's questions and AI answers for one workspace. Used in the
 * AI side panel (`variant="panel"`) and on the /ask page. Enter sends, Shift+Enter adds a line. Progress and
 * results are announced in a polite live region.
 */
@Component({
  selector: 'eb-ask-conversation',
  imports: [IconComponent, AskAnswerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './ask-conversation.component.html',
  styleUrl: './ask-conversation.component.scss',
  host: { '[class.is-page]': "variant() === 'page'" },
})
export class AskConversationComponent {
  private readonly session = inject(AskSession);
  private readonly actions = inject(AskActions);
  private readonly auth = inject(AuthService);

  readonly context = input.required<AskContext>();
  readonly variant = input<'panel' | 'page'>('panel');
  /** Prefills the question box once (e.g. from the Home page); the user still presses Ask unless `autoSend`. */
  readonly initialQuestion = input<string | null>(null);
  /** Sends the initial question right away (the user already pressed send on the Home composer). */
  readonly autoSend = input(false);

  protected readonly max = MAX_QUESTION;
  protected readonly examples = EXAMPLES;
  protected readonly question = signal('');
  /** Limit the question to the page's dataset (when there is one). */
  protected readonly onlyDataset = signal(true);
  private readonly box = viewChild<ElementRef<HTMLTextAreaElement>>('box');
  private readonly list = viewChild<ElementRef<HTMLElement>>('list');

  /** This browser session's side-panel turns of the workspace (saved conversations live on /ask). */
  protected readonly turns = computed(() =>
    this.session.turns().filter((t) => t.workspaceId === this.context().workspaceId && t.conversationId === undefined),
  );
  protected readonly asking = computed(() => this.turns().some((t) => t.state === 'asking'));
  protected readonly canEdit = computed(() => isContributor(this.context().myRole, this.auth.roles()));
  protected readonly canBuild = computed(() => canBuildDatasets(this.context().myRole, this.auth.roles()));
  protected readonly canAdd = computed(() => !!this.context().addToDashboard);
  protected readonly remaining = computed(() => this.max - this.question().length);
  protected readonly canSend = computed(() => !!this.question().trim() && this.remaining() >= 0 && !this.asking());

  /** Text of the polite live region. */
  protected readonly announcement = computed(() => {
    const last = this.turns().at(-1);
    if (!last) return '';
    if (last.state === 'asking') return 'Asking the AI assistant…';
    if (last.state === 'failed') return `The AI assistant could not answer. ${last.error?.message ?? ''}`;
    return `AI answer ready: ${last.answer?.title ?? 'untitled'}.`;
  });

  constructor() {
    afterNextRender(() => {
      const initial = this.initialQuestion()?.trim();
      if (initial) this.question.set(initial.slice(0, MAX_QUESTION));
      if (initial && this.autoSend()) this.send();
      if (this.variant() === 'panel' || initial) this.focus();
    });
    // Keep the newest turn in view.
    effect(() => {
      const count = this.turns().length;
      const state = this.turns().at(-1)?.state;
      untracked(() => {
        if (count && state) setTimeout(() => this.list()?.nativeElement.lastElementChild?.scrollIntoView?.({ block: 'nearest' }));
      });
    });
  }

  focus(): void {
    this.box()?.nativeElement.focus();
  }

  send(): void {
    if (!this.canSend()) return;
    const ctx = this.context();
    const datasetId = ctx.datasetId && this.onlyDataset() ? ctx.datasetId : null;
    this.session.ask(ctx.workspaceId, this.question(), datasetId);
    this.question.set('');
  }

  useExample(text: string): void {
    this.question.set(text);
    this.focus();
  }

  onKey(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      this.send();
    }
  }

  clear(): void {
    this.session.clear(this.context().workspaceId);
    this.focus();
  }

  retry(turn: AskTurn): void {
    this.session.retry(turn.id);
  }

  /** A clarification option: the question is asked again with the choice added. */
  choose(turn: AskTurn, option: string): void {
    if (this.asking()) return;
    this.session.ask(turn.workspaceId, clarifiedQuestion(turn.question, option).slice(0, MAX_QUESTION), turn.scopeDatasetId);
  }

  open(turn: AskTurn): void {
    this.actions.openInDesigner(turn);
  }

  save(turn: AskTurn): void {
    void this.actions.saveAsReport(turn);
  }

  addToDashboard(turn: AskTurn): void {
    const add = this.context().addToDashboard;
    if (add) void this.actions.addToDashboard(turn, add);
  }

  createDataset(turn: AskTurn): void {
    void this.actions.createDataset(turn);
  }
}
