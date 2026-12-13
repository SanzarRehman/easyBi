import { ChangeDetectionStrategy, Component, DestroyRef, HostListener, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { KnowledgeAiUse } from '@core/api/knowledge-models';
import { SetupApi } from '@core/api/setup-api.service';
import { SetupStatus } from '@core/api/setup-models';
import { ToastService } from '@core/notify/toast.service';
import { SchemaPrepareService } from '@features/knowledge/schema-prepare.service';
import { CreateService } from '@layout/create.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { firstValueFrom, of } from 'rxjs';
import { SetupOverviewComponent } from './setup-overview.component';
import { SetupStepComponent } from './setup-step.component';
import { STEP_META, SetupAction, SetupActionKind, isRunning, progressPercent } from './setup-steps';

/** How often the page refreshes while a scan, description job or join check runs. */
export const SETUP_POLL_MS = 3000;

function idOrNull(value: unknown): number | null {
  const n = typeof value === 'number' ? value : typeof value === 'string' && value ? Number(value) : NaN;
  return Number.isInteger(n) && n > 0 ? n : null;
}

/**
 * /setup (stewards and administrators): the guided way from a database to asking questions. Without a connection it
 * lists every connection with its schemas' progress; /setup/:connectionId/:schemaId? shows the seven steps of one
 * schema (connect, scan, describe with AI, review, relationships, business terms, ready), each with its state, its
 * numbers and one clear next action that runs in place (test, scan, prepare, check joins) or opens the page that
 * does it. The page reloads when the user comes back to the tab, and every few seconds while a job runs.
 * /setup?schema=ID (from the Knowledge page) opens the connection that holds the schema.
 */
@Component({
  selector: 'eb-setup-page',
  imports: [RouterLink, IconComponent, PageHeaderComponent, ErrorStateComponent, SkeletonComponent, SetupOverviewComponent, SetupStepComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './setup-page.component.html',
  styleUrl: './setup-page.component.scss',
})
export class SetupPageComponent {
  private readonly api = inject(SetupApi);
  private readonly connections = inject(ConnectionApi);
  private readonly knowledge = inject(KnowledgeApi);
  private readonly preparer = inject(SchemaPrepareService);
  private readonly creator = inject(CreateService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);

  /** Route parameters (component input binding). */
  readonly connectionId = input<number | null, unknown>(null, { transform: idOrNull });
  readonly schemaId = input<number | null, unknown>(null, { transform: idOrNull });
  /** ?schema=ID: find its connection. */
  readonly schema = input<number | null, unknown>(null, { transform: idOrNull });

  protected readonly overview = rxResource({ loader: () => this.api.connections() });
  protected readonly status = rxResource({
    request: () => ({ connection: this.connectionId(), schema: this.schemaId() }),
    loader: ({ request }) => (request.connection === null ? of(null) : this.api.status(request.connection, request.schema)),
  });

  protected readonly busy = signal<SetupActionKind | null>(null);
  protected readonly view = computed<SetupStatus | null>(() => this.status.value() ?? null);
  protected readonly percent = computed(() => {
    const v = this.view();
    return v ? progressPercent(v.requiredDone, v.requiredTotal) : 0;
  });
  protected readonly nextTitle = computed(() => {
    const v = this.view();
    return v ? STEP_META[v.next].title : '';
  });
  protected readonly connectionList = computed(() => this.overview.value()?.connections ?? []);

  constructor() {
    const destroyRef = inject(DestroyRef);
    let timer: ReturnType<typeof setTimeout> | null = null;
    const stop = () => {
      if (timer !== null) clearTimeout(timer);
      timer = null;
    };
    destroyRef.onDestroy(stop);
    // Follow running jobs: reload a little later while any step is in progress.
    effect(() => {
      const running = isRunning(this.view());
      untracked(() => {
        stop();
        if (running) timer = setTimeout(() => this.reload(), SETUP_POLL_MS);
      });
    });
    // /setup?schema=ID: open the connection that holds it.
    effect(() => {
      const wanted = this.schema();
      const list = this.overview.value()?.connections;
      if (wanted === null || this.connectionId() !== null || !list) return;
      const owner = list.find((c) => c.schemas.some((s) => s.id === wanted));
      untracked(() => {
        if (owner) void this.router.navigate(['/setup', owner.connection.id, wanted], { replaceUrl: true });
      });
    });
  }

  /** Coming back to the tab (after fixing something elsewhere) shows the current state. */
  @HostListener('document:visibilitychange')
  onVisible(): void {
    if (typeof document !== 'undefined' && document.visibilityState === 'visible') this.reload();
  }

  protected reload(): void {
    if (this.connectionId() !== null) this.status.reload();
    this.overview.reload();
  }

  protected chooseConnection(value: string): void {
    const id = idOrNull(value);
    void this.router.navigate(id === null ? ['/setup'] : ['/setup', id]);
  }

  protected chooseSchema(value: string): void {
    const c = this.connectionId();
    const id = idOrNull(value);
    if (c !== null && id !== null) void this.router.navigate(['/setup', c, id]);
  }

  protected async run(action: SetupAction): Promise<void> {
    const v = this.view();
    if (!v || this.busy() !== null) return;
    this.busy.set(action.kind);
    try {
      switch (action.kind) {
        case 'test': {
          const result = await firstValueFrom(this.connections.testSaved(v.connection.id, { silent: false }));
          if (result.ok) this.toast.success(`“${v.connection.name}” answered in ${result.millis} ms.`);
          else this.toast.error(result.message || 'The connection test failed.', 'Test failed');
          break;
        }
        case 'scan': {
          const job = await firstValueFrom(this.connections.scan(v.connection.id));
          this.toast.success(`Scan #${job} started. This page follows it.`);
          break;
        }
        case 'prepare':
          if (v.schema) await this.preparer.prepare(v.schema.id, v.schema.name);
          break;
        case 'check-joins':
          if (v.schema) {
            await firstValueFrom(this.knowledge.startJoinCheck(v.schema.id));
            this.toast.success(`Checking the joins of ${v.schema.name} against the data.`);
          }
          break;
        case 'ask':
          void this.router.navigate(['/ask']);
          break;
        case 'create-report':
          await this.creator.create('report');
          break;
        case 'create-dashboard':
          await this.creator.create('dashboard');
          break;
        case 'link':
          if (action.link) void this.router.navigate([...action.link], { queryParams: action.queryParams });
          break;
      }
    } catch {
      // The HTTP layer already showed the error (or the test's own message did).
    } finally {
      this.busy.set(null);
      this.reload();
    }
  }

  protected async setAiUse(value: KnowledgeAiUse): Promise<void> {
    const v = this.view();
    if (!v?.schema || !v.detail || value === v.detail.aiUse) return;
    this.busy.set('link');
    try {
      await firstValueFrom(this.knowledge.setAiUse(v.schema.id, value));
      this.toast.success(value === 'APPROVED_ONLY' ? `Ask now reads only reviewed text in ${v.schema.name}.` : `Ask may now read AI drafts in ${v.schema.name}, marked as drafts.`);
    } catch {
      // shown by the HTTP layer
    } finally {
      this.busy.set(null);
      this.reload();
    }
  }
}
