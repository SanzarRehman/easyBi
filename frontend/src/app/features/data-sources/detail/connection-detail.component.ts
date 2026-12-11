import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectionView } from '@core/api/connection-models';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { TabItem, TabsComponent } from '@shared/components/tabs/tabs.component';
import { AgoPipe, CountPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { catchError, forkJoin, map, of } from 'rxjs';
import { ConnectionActions } from '../connection-actions.service';
import { ConnectorIconComponent } from '../connector-icon.component';
import { CATEGORY_LABELS, STATUS_META, copySourceName, importKind, isLive, typeLabel } from '../connector-meta';
import { VirtualTableListComponent } from '@features/virtual-tables/virtual-table-list.component';
import { CopiesComponent } from './copies.component';
import { ImportedTablesComponent } from './imported-tables.component';
import { RunHistoryComponent } from './run-history.component';

type Tab = 'overview' | 'tables' | 'runs' | 'sql' | 'copies';

const IMPORT_TABS: readonly Tab[] = ['overview', 'tables', 'runs'];
const LIVE_TABS: readonly Tab[] = ['overview', 'sql', 'copies'];

export interface SettingRow {
  label: string;
  value: string;
  secret: boolean;
}

/** Settings as label/value rows (secrets only as "Set" / "Not set"), in the type's field order. */
export function settingRows(c: ConnectionView, fields: readonly { name: string; label: string; secret: boolean; kind: string }[]): SettingRow[] {
  const rows: SettingRow[] = [];
  for (const f of fields) {
    if (f.secret) {
      if (f.name in (c.secretsSet ?? {})) rows.push({ label: f.label, value: c.secretsSet[f.name] ? 'Set' : 'Not set', secret: true });
      continue;
    }
    const v = c.config?.[f.name];
    if (v === undefined || v === null || v === '') continue;
    const text = Array.isArray(v)
      ? v.join(', ')
      : typeof v === 'object'
        ? Object.keys(v as object).join(', ')
        : typeof v === 'boolean'
          ? v
            ? 'Yes'
            : 'No'
          : String(v);
    if (text) rows.push({ label: f.label, value: text, secret: false });
  }
  return rows;
}

/**
 * One connection: summary and settings, actions (test, scan, import, edit, enable/disable, delete), a link to its
 * catalog view (live sources), and tabs (`?tab=`): Imported tables and Run history for import sources (a database
 * copy links back to its live connection); Custom SQL tables and Copies for live databases.
 */
@Component({
  selector: 'eb-connection-detail',
  imports: [
    RouterLink,
    IconComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    StatusPillComponent,
    TabsComponent,
    AgoPipe,
    CountPipe,
    DateTimePipe,
    ConnectorIconComponent,
    ImportedTablesComponent,
    RunHistoryComponent,
    VirtualTableListComponent,
    CopiesComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './connection-detail.component.html',
  styleUrl: './connection-detail.component.scss',
})
export class ConnectionDetailComponent {
  private readonly api = inject(ConnectionApi);
  private readonly actions = inject(ConnectionActions);
  private readonly router = inject(Router);
  private readonly breadcrumbs = inject(BreadcrumbService);

  readonly id = input.required<number, unknown>({ transform: (v: unknown) => Number(v) });
  /** Query parameter ?tab=. */
  readonly tab = input<string | undefined>(undefined);

  protected readonly connection = rxResource({ request: () => this.id(), loader: ({ request }) => this.api.get(request) });
  /** Field labels for the settings summary; the summary falls back to raw names if the types cannot load. */
  protected readonly types = rxResource({ loader: () => this.api.types().pipe(catchError(() => of([]))) });
  protected readonly busy = signal<'test' | 'scan' | 'toggle' | null>(null);
  protected readonly selected = signal<Tab>('overview');
  protected readonly statusMeta = STATUS_META;
  protected readonly statusOf = (status: string) => STATUS_META[status as keyof typeof STATUS_META] ?? STATUS_META.ERROR;
  protected readonly categoryLabels = CATEGORY_LABELS;

  protected readonly live = computed(() => {
    const c = this.connection.value();
    return !!c && isLive(c);
  });
  protected readonly kind = computed(() => {
    const c = this.connection.value();
    return c ? importKind(c) : null;
  });
  protected readonly hasTabs = computed(() => this.live() || !!this.kind());
  protected readonly tabs = computed<TabItem[]>(() => {
    if (this.live()) {
      return [
        { id: 'overview', label: 'Overview' },
        { id: 'sql', label: 'Custom SQL tables' },
        { id: 'copies', label: 'Copies' },
      ];
    }
    return [
      { id: 'overview', label: 'Overview' },
      { id: 'tables', label: this.kind() === 'copy' ? 'Copied tables' : 'Imported tables', count: this.connection.value()?.tableCount ?? null },
      { id: 'runs', label: 'Run history' },
    ];
  });
  protected readonly typeLabel = typeLabel;
  /** For a database copy: the live connection it copies (found through its tables' source, else its name). */
  protected readonly copySource = rxResource({
    request: () => (this.kind() === 'copy' ? this.connection.value() : undefined),
    loader: ({ request }) =>
      forkJoin([this.api.tables(request!.id).pipe(catchError(() => of([]))), this.api.list()]).pipe(
        map(([tables, list]) => {
          const key = tables.map((t) => t.options?.['sourceConnection']).find((k): k is string => typeof k === 'string');
          const name = copySourceName(request!.name);
          return list.find((c) => (key ? c.key === key : c.name === name && isLive(c))) ?? null;
        }),
        catchError(() => of(null)),
      ),
  });
  protected readonly settings = computed(() => {
    const c = this.connection.value();
    if (!c) return [];
    const type = (this.types.value() ?? []).find((t) => t.type === c.type);
    const fields = type?.fields ?? Object.keys(c.config ?? {}).map((name) => ({ name, label: name, secret: false, kind: 'text' }));
    return settingRows(c, fields);
  });

  constructor() {
    effect(() => {
      const tab = this.tab();
      const allowed = this.live() ? LIVE_TABS : IMPORT_TABS;
      untracked(() => this.selected.set(allowed.includes(tab as Tab) ? (tab as Tab) : 'overview'));
    });
    effect(() => {
      const c = this.connection.value();
      untracked(() =>
        this.breadcrumbs.set([
          { label: 'Connections', url: '/data/connections' },
          { label: c?.name ?? 'Connection', url: null },
        ]),
      );
    });
  }

  selectTab(tab: string): void {
    this.selected.set(tab as Tab);
    void this.router.navigate([], { queryParams: { tab: tab === 'overview' ? null : tab }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  test(c: ConnectionView): void {
    this.run('test', () => this.actions.test(c).subscribe((updated) => this.settle(updated)));
  }

  scan(c: ConnectionView): void {
    this.run('scan', () =>
      this.actions.scan(c).subscribe((id) => {
        this.busy.set(null);
        if (id !== null) this.connection.reload();
      }),
    );
  }

  toggle(c: ConnectionView): void {
    this.run('toggle', () =>
      this.actions.setEnabled(c, c.status === 'DISABLED').subscribe({
        next: (saved) => this.settle(saved),
        error: () => this.busy.set(null),
      }),
    );
  }

  async remove(c: ConnectionView): Promise<void> {
    if (await this.actions.delete(c)) void this.router.navigate(['/data/connections']);
  }

  private run(kind: 'test' | 'scan' | 'toggle', work: () => void): void {
    if (this.busy()) return;
    this.busy.set(kind);
    work();
  }

  private settle(updated: ConnectionView): void {
    this.busy.set(null);
    this.connection.set(updated);
  }
}
