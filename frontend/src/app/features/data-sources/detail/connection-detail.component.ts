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
import { catchError, of } from 'rxjs';
import { ConnectionActions } from '../connection-actions.service';
import { ConnectorIconComponent } from '../connector-icon.component';
import { CATEGORY_LABELS, STATUS_META, importKind, isLive } from '../connector-meta';
import { ImportedTablesComponent } from './imported-tables.component';
import { RunHistoryComponent } from './run-history.component';

type Tab = 'overview' | 'tables' | 'runs';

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
 * catalog view (live sources), and for import sources the Imported tables and Run history tabs (`?tab=`).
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
  protected readonly tabs = computed<TabItem[]>(() => [
    { id: 'overview', label: 'Overview' },
    { id: 'tables', label: 'Imported tables', count: this.connection.value()?.tableCount ?? null },
    { id: 'runs', label: 'Run history' },
  ]);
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
      untracked(() => this.selected.set(tab === 'tables' || tab === 'runs' ? tab : 'overview'));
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
