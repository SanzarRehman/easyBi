import { ChangeDetectionStrategy, Component, ElementRef, afterNextRender, computed, effect, inject, input, signal, untracked, viewChild } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { ConversationList } from '@core/ai/conversation-list.service';
import { ConversationApi } from '@core/api/conversation-api.service';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { ConversationDetail, WorkspaceView } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { WorkspaceContext } from '@shared/workspace/workspace-context.service';
import { WorkspaceSwitcherComponent } from '@shared/workspace/workspace-switcher.component';
import { canBuildDatasets, isContributor } from '@features/datasets/dataset-permissions';
import { AskActions } from './ask-actions.service';
import { AskAnswerComponent, clarifiedQuestion } from './ask-answer.component';
import { AskSession, AskTurn, MAX_QUESTION } from './ask-session.service';

const EXAMPLES = ['How many tasks were created per month this year?', 'Which processes have the most open tasks?', 'Average duration by process'];

/**
 * /ask and /ask/:conversationId: a saved conversation, chat style. Answers are cards (chart, explanation,
 * actions); the composer stays at the bottom and follow-up questions use the earlier turns as context. A new
 * conversation is created by the first question (in the chosen space); the URL then becomes /ask/<id>.
 */
@Component({
  selector: 'eb-conversation-page',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, WorkspaceSwitcherComponent, AskAnswerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './conversation-page.component.html',
  styleUrl: './conversation-page.component.scss',
})
export class ConversationPageComponent {
  private readonly api = inject(ConversationApi);
  private readonly workspaceApi = inject(WorkspaceApi);
  private readonly list = inject(ConversationList);
  private readonly session = inject(AskSession);
  private readonly actions = inject(AskActions);
  private readonly auth = inject(AuthService);
  private readonly context = inject(WorkspaceContext);
  private readonly router = inject(Router);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);
  private readonly crumbs = inject(BreadcrumbService);

  /** Route parameter and query parameters (component input binding). */
  readonly conversationId = input<string | null>(null);
  readonly q = input<string | null>(null);
  readonly send = input<string | null>(null);
  readonly workspaceId = input<string | null>(null);
  readonly datasetId = input<string | null>(null);

  protected readonly max = MAX_QUESTION;
  protected readonly examples = EXAMPLES;
  protected readonly question = signal('');
  protected readonly workspaces = signal<WorkspaceView[] | null>(null);
  protected readonly detail = signal<ConversationDetail | null>(null);
  protected readonly loadError = signal<unknown>(null);
  protected readonly loading = signal(false);
  protected readonly renaming = signal(false);
  /** The conversation shown: from the route, or the one the first question created. */
  protected readonly currentId = signal<number | null>(null);
  /** Turns of a new conversation before the server answered (no id yet). */
  private readonly pendingIds = signal<number[]>([]);
  private readonly box = viewChild<ElementRef<HTMLTextAreaElement>>('box');
  private readonly history = viewChild<ElementRef<HTMLElement>>('history');

  protected readonly turns = computed(() => {
    const id = this.currentId();
    const pending = this.pendingIds();
    return this.session.turns().filter((t) => (id !== null && t.conversationId === id) || pending.includes(t.id));
  });
  protected readonly asking = computed(() => this.turns().some((t) => t.state === 'asking'));
  protected readonly workspace = computed(() => {
    const id = this.detail()?.workspaceId ?? this.context.current();
    return this.workspaces()?.find((w) => w.id === id) ?? null;
  });
  protected readonly canEdit = computed(() => isContributor(this.workspace()?.myRole, this.auth.roles()));
  protected readonly canBuild = computed(() => canBuildDatasets(this.workspace()?.myRole, this.auth.roles()));
  protected readonly canSend = computed(
    () => !!this.question().trim() && this.question().length <= MAX_QUESTION && !this.asking() && (this.currentId() !== null || this.context.current() !== null),
  );
  protected readonly title = computed(() => this.detail()?.title ?? 'New conversation');

  constructor() {
    // Load the conversation of the route (or start a new one).
    effect(() => {
      const raw = this.conversationId();
      untracked(() => this.open(raw ? Number(raw) : null));
    });
    effect(() => {
      const title = this.title();
      untracked(() => this.crumbs.set([{ label: 'Ask AI', url: '/ask' }, { label: title, url: null }]));
    });
    // Keep the newest turn in view.
    effect(() => {
      const count = this.turns().length;
      const state = this.turns().at(-1)?.state;
      untracked(() => {
        if (count && state) setTimeout(() => this.history()?.nativeElement.lastElementChild?.scrollIntoView?.({ block: 'nearest' }));
      });
    });
    afterNextRender(() => {
      const ws = Number(this.workspaceId());
      if (ws) this.context.set(ws);
      const initial = this.q()?.trim();
      if (initial) {
        this.question.set(initial.slice(0, MAX_QUESTION));
        if (this.send() === '1' && !this.conversationId()) void this.submit(Number(this.datasetId()) || null);
      }
      this.box()?.nativeElement.focus();
    });
  }

  private open(id: number | null): void {
    if (id === this.currentId() && id !== null) return;
    this.currentId.set(id);
    this.pendingIds.set([]);
    this.detail.set(null);
    this.loadError.set(null);
    this.renaming.set(false);
    if (id === null) return;
    this.loading.set(true);
    // The space switcher is not shown for a saved conversation: load the spaces for its name and the user's role.
    if (!this.workspaces()) this.workspaceApi.list().subscribe({ next: (list) => this.workspaces.set(list), error: () => this.workspaces.set([]) });
    this.api.get(id).subscribe({
      next: (detail) => {
        this.loading.set(false);
        this.detail.set(detail);
        // Turns asked in this browser session are already on screen (with their results): keep them.
        const asked = (detail.messages ?? []).filter((m) => m.role === 'USER').length;
        const known = this.session.turnsOf(detail.id).filter((t) => t.state !== 'asking').length;
        if (known !== asked) this.session.loadConversation(detail);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.loadError.set(e);
      },
    });
  }

  reload(): void {
    const id = this.currentId();
    this.currentId.set(null);
    this.open(id);
  }

  async submit(datasetId: number | null = null): Promise<void> {
    if (!this.canSend()) return;
    const text = this.question();
    this.question.set('');
    const id = this.currentId();
    const workspaceId = this.detail()?.workspaceId ?? this.context.current()!;
    await this.track(() => this.session.askSaved(id, workspaceId, text, datasetId));
  }

  /**
   * Runs a question through the session. Before the conversation exists its turns have no id to filter on, so they
   * are tracked here; once the server answered, the page takes the conversation's id and address.
   */
  private async track(start: () => Promise<ConversationDetail | null>): Promise<void> {
    const isNew = this.currentId() === null;
    const before = new Set(this.session.turns().map((t) => t.id));
    const promise = start();
    if (isNew) {
      const added = this.session.turns().filter((t) => !before.has(t.id)).map((t) => t.id);
      this.pendingIds.update((ids) => [...ids, ...added]);
    }
    const detail = await promise;
    if (!detail) return;
    this.detail.set(detail);
    if (isNew) {
      this.currentId.set(detail.id);
      this.pendingIds.set([]);
      // The new conversation gets its own address; its turns stay in the session, so nothing is asked again.
      void this.router.navigate(['/ask', detail.id], { replaceUrl: true });
    }
    this.list.reload();
  }

  /** A clarification option: asked as a follow-up, the question with the choice added. */
  async choose(turn: AskTurn, option: string): Promise<void> {
    if (this.asking()) return;
    this.question.set(clarifiedQuestion(turn.question, option).slice(0, MAX_QUESTION));
    await this.submit(turn.scopeDatasetId);
  }

  onKey(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      void this.submit();
    }
  }

  useExample(text: string): void {
    this.question.set(text);
    this.box()?.nativeElement.focus();
  }

  newConversation(): void {
    void this.router.navigate(['/ask']);
  }

  async rename(title: string): Promise<void> {
    const id = this.currentId();
    const t = title.trim();
    if (id === null || !t) return;
    try {
      const detail = await this.patchConversation(id, { title: t.slice(0, 200) });
      this.detail.update((d) => (d ? { ...d, title: detail.title, titleCustom: true } : d));
      this.renaming.set(false);
      this.list.reload();
    } catch {
      /* toast shown by the interceptor */
    }
  }

  async archive(): Promise<void> {
    const id = this.currentId();
    if (id === null) return;
    try {
      await this.patchConversation(id, { archived: true });
      this.toast.success('Conversation archived.');
      this.list.reload();
      void this.router.navigate(['/ask']);
    } catch {
      /* toast shown by the interceptor */
    }
  }

  async remove(): Promise<void> {
    const id = this.currentId();
    if (id === null) return;
    const ok = await this.dialogs.confirm({
      title: 'Delete this conversation?',
      message: 'Its questions and answers are deleted. Reports you saved from it stay.',
      confirmLabel: 'Delete conversation',
      danger: true,
    });
    if (!ok) return;
    this.api.delete(id).subscribe({
      next: () => {
        this.session.forgetConversation(id);
        this.toast.success('Conversation deleted.');
        this.list.reload();
        void this.router.navigate(['/ask']);
      },
      error: (e: unknown) => this.toast.error(errorMessage(e)),
    });
  }

  private patchConversation(id: number, patch: { title?: string; archived?: boolean }): Promise<ConversationDetail> {
    return new Promise((resolve, reject) => this.api.update(id, patch).subscribe({ next: resolve, error: reject }));
  }

  // ---- Answer actions -----------------------------------------------------------------------------------------
  open_(turn: AskTurn): void {
    this.actions.openInDesigner(turn);
  }

  save(turn: AskTurn): void {
    void this.actions.saveAsReport(turn);
  }

  createDataset(turn: AskTurn): void {
    void this.actions.createDataset(turn);
  }

  retry(turn: AskTurn): void {
    void this.track(() => this.session.retrySaved(turn.id));
  }
}
