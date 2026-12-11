import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ChangeDetectionStrategy, Component, WritableSignal, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectionView, ConnectorCategory } from '@core/api/connection-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { AgoPipe, CountPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { ConnectionActions } from '../connection-actions.service';
import { ConnectorIconComponent } from '../connector-icon.component';
import { CATEGORY_LABELS, CATEGORY_ORDER, STATUS_META, filterConnections, importKind, isLive, typeLabel } from '../connector-meta';

type Busy = 'test' | 'scan' | 'toggle';

/** All connections with status, last test, usage and origin; filter by category and text; row actions. `?q=` pre-fills the search. */
@Component({
  selector: 'eb-connection-list',
  imports: [
    RouterLink,
    CdkMenu,
    CdkMenuItem,
    CdkMenuTrigger,
    IconComponent,
    PageHeaderComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    AgoPipe,
    CountPipe,
    DateTimePipe,
    ConnectorIconComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './connection-list.component.html',
  styleUrl: './connection-list.component.scss',
})
export class ConnectionListComponent {
  private readonly api = inject(ConnectionApi);
  private readonly actions = inject(ConnectionActions);
  private readonly router = inject(Router);

  /** Query parameter ?q= (e.g. from a feed item). */
  readonly q = input<string | undefined>(undefined);

  protected readonly connections = rxResource({ loader: () => this.api.list() });
  protected readonly category = signal<ConnectorCategory | ''>('');
  protected readonly query = signal('');
  protected readonly categories = CATEGORY_ORDER;
  protected readonly categoryLabels = CATEGORY_LABELS;
  protected readonly statusMeta = STATUS_META;
  protected readonly statusOf = (status: string) => STATUS_META[status as keyof typeof STATUS_META] ?? STATUS_META.ERROR;
  protected readonly list = computed(() => filterConnections(this.connections.value() ?? [], this.category(), this.query()));
  protected readonly filtered = computed(() => !!this.category() || !!this.query().trim());
  protected readonly busy = signal<ReadonlyMap<number, Busy>>(new Map());

  protected readonly live = isLive;
  protected readonly importKind = importKind;
  protected readonly typeLabel = typeLabel;

  constructor() {
    effect(() => {
      const q = this.q();
      if (q) untracked(() => this.query.set(q));
    });
  }

  clearFilters(): void {
    this.category.set('');
    this.query.set('');
  }

  test(c: ConnectionView): void {
    this.track(c, 'test', () => this.actions.test(c).subscribe((updated) => this.done(c, updated)));
  }

  scan(c: ConnectionView): void {
    this.track(c, 'scan', () => this.actions.scan(c).subscribe(() => this.done(c)));
  }

  toggle(c: ConnectionView): void {
    this.track(c, 'toggle', () =>
      this.actions.setEnabled(c, c.status === 'DISABLED').subscribe({
        next: (saved) => this.done(c, saved),
        error: () => this.done(c),
      }),
    );
  }

  edit(c: ConnectionView): void {
    void this.router.navigate(['/data/connections', c.id, 'edit']);
  }

  async remove(c: ConnectionView): Promise<void> {
    if (await this.actions.delete(c)) {
      this.connections.update((list) => (list ?? []).filter((x) => x.id !== c.id));
    }
  }

  protected busyWith(c: ConnectionView): Busy | null {
    return this.busy().get(c.id) ?? null;
  }

  private track(c: ConnectionView, kind: Busy, work: () => void): void {
    if (this.busy().has(c.id)) return;
    this.busy.update((m) => new Map(m).set(c.id, kind));
    work();
  }

  private done(c: ConnectionView, updated?: ConnectionView): void {
    clear(this.busy, c.id);
    if (updated) this.connections.update((list) => (list ?? []).map((x) => (x.id === c.id ? updated : x)));
  }
}

function clear(map: WritableSignal<ReadonlyMap<number, Busy>>, id: number): void {
  map.update((m) => {
    const next = new Map(m);
    next.delete(id);
    return next;
  });
}
