import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, numberAttribute, signal, untracked, viewChild } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ApiFieldError } from '@core/api/models';
import { VirtualTableApi } from '@core/api/virtual-table-api.service';
import { VIRTUAL_DESCRIPTION_MAX, VIRTUAL_SQL_MAX, VirtualValidation } from '@core/api/virtual-table-models';
import { AuthService } from '@core/auth/auth.service';
import { CONNECTION_ADMINS, VIRTUAL_TABLE_AUTHORS } from '@core/auth/roles';
import { ApiError, apiFieldErrors, errorMessage } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, CountPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { SqlEditorComponent } from '@shared/sql/sql-editor.component';
import { catchError, firstValueFrom, map, of } from 'rxjs';
import { isLive } from '@features/data-sources/connector-meta';
import { POLICY_WARNING, STATUS_HINTS, nameError } from './virtual-table-meta';

function optionalId(value: unknown): number | null {
  const n = numberAttribute(value, NaN);
  return Number.isFinite(n) && n > 0 ? n : null;
}

/**
 * A custom SQL table (/catalog/custom-sql/new?connectionId= and /catalog/custom-sql/:id). Authors write the SQL,
 * check it (columns, tables read, policy warnings; errors with their code, the position underlined), save, refresh
 * and delete. Readers see the same page read-only.
 */
@Component({
  selector: 'eb-virtual-table-editor',
  imports: [
    NgTemplateOutlet,
    RouterLink,
    IconComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    StatusPillComponent,
    AgoPipe,
    CountPipe,
    DateTimePipe,
    SqlEditorComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './virtual-table-editor.component.html',
  styleUrl: './virtual-table-editor.component.scss',
})
export class VirtualTableEditorComponent {
  private readonly api = inject(VirtualTableApi);
  private readonly connectionApi = inject(ConnectionApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);
  private readonly breadcrumbs = inject(BreadcrumbService);

  /** Route parameter (absent on /new). */
  readonly id = input<number | null, unknown>(null, { transform: optionalId });
  /** Query parameter of /new: the connection to write the SQL for. */
  readonly connectionId = input<number | null, unknown>(null, { transform: optionalId });

  protected readonly sqlMax = VIRTUAL_SQL_MAX;
  protected readonly descriptionMax = VIRTUAL_DESCRIPTION_MAX;
  protected readonly policyWarning = POLICY_WARNING;
  protected readonly statusHints = STATUS_HINTS;

  protected readonly canAuthor = computed(() => this.auth.hasAnyRole(VIRTUAL_TABLE_AUTHORS));
  protected readonly isNew = computed(() => this.id() === null);
  protected readonly readonly = computed(() => !this.canAuthor());

  protected readonly view = rxResource({
    request: () => this.id() ?? undefined,
    loader: ({ request }) => this.api.get(request),
  });
  /** Live connections an author can write SQL for (the admins' connection list). */
  protected readonly connections = rxResource({
    request: () => (this.isNew() && this.canAuthor() ? true : undefined),
    loader: () =>
      this.connectionApi.list().pipe(
        map((list) => list.filter((c) => isLive(c)).sort((a, b) => a.name.localeCompare(b.name))),
        catchError(() => of([])),
      ),
  });

  protected readonly chosenConnection = signal<number | null>(null);
  protected readonly name = signal('');
  protected readonly description = signal('');
  protected readonly sql = signal('');
  protected readonly touched = signal(false);
  protected readonly nameConflict = signal<string | null>(null);

  protected readonly validation = signal<VirtualValidation | null>(null);
  /** The SQL the shown check result belongs to. */
  protected readonly checkedSql = signal<string | null>(null);
  protected readonly errors = signal<ApiFieldError[]>([]);
  /** Errors that are not about the SQL text (shown above the form). */
  protected readonly formError = signal<string | null>(null);
  protected readonly busy = signal<'check' | 'save' | 'refresh' | 'delete' | null>(null);

  private readonly editor = viewChild(SqlEditorComponent);

  protected readonly targetConnection = computed(() => this.view.value()?.connectionId ?? this.chosenConnection() ?? this.connectionId());
  protected readonly connectionName = computed(() => {
    const v = this.view.value();
    if (v) return v.connectionName;
    const id = this.targetConnection();
    return (this.connections.value() ?? []).find((c) => c.id === id)?.name ?? null;
  });
  protected readonly nameProblem = computed(() => (this.isNew() ? (this.nameConflict() ?? nameError(this.name())) : null));
  protected readonly stale = computed(() => this.checkedSql() !== null && this.checkedSql() !== this.sql());
  /** Warnings of the latest check, else those stored with the table. */
  protected readonly warnings = computed(() => this.validation()?.warnings ?? this.view.value()?.warnings ?? []);
  protected readonly dirty = computed(() => {
    const v = this.view.value();
    if (!v) return true;
    return v.sql !== this.sql() || (v.description ?? '') !== this.description();
  });
  protected readonly canCheck = computed(() => this.canAuthor() && !!this.targetConnection() && !!this.sql().trim() && !this.busy());
  protected readonly canSave = computed(
    () => this.canAuthor() && !this.busy() && !!this.sql().trim() && !!this.targetConnection() && (this.isNew() ? !nameError(this.name()) : this.dirty()),
  );
  /** Where Cancel and Delete go: the connection page for admins who came from it, else the list. */
  protected readonly backLink = computed(() => {
    const connectionId = this.targetConnection();
    if (connectionId && this.auth.hasAnyRole(CONNECTION_ADMINS)) return { path: ['/data/connections', connectionId], query: { tab: 'sql' } };
    return { path: ['/catalog/custom-sql'], query: {} };
  });

  constructor() {
    effect(() => {
      const v = this.view.value();
      untracked(() => {
        if (!v) return;
        this.sql.set(v.sql);
        this.description.set(v.description ?? '');
      });
    });
    effect(() => {
      const v = this.view.value();
      const isNew = this.isNew();
      untracked(() =>
        this.breadcrumbs.set([
          { label: 'Custom SQL tables', url: '/catalog/custom-sql' },
          { label: isNew ? 'New custom SQL table' : (v?.name ?? 'Custom SQL table'), url: null },
        ]),
      );
    });
  }

  protected setSql(value: string): void {
    this.sql.set(value);
    if (this.errors().length) this.errors.set([]);
  }

  protected setName(value: string): void {
    this.name.set(value.trim().toLowerCase());
    this.nameConflict.set(null);
  }

  protected pickConnection(value: string): void {
    this.chosenConnection.set(value ? Number(value) : null);
    this.validation.set(null);
    this.checkedSql.set(null);
  }

  async check(): Promise<void> {
    const connectionId = this.targetConnection();
    if (!this.canCheck() || !connectionId) return;
    const sql = this.sql();
    this.busy.set('check');
    this.formError.set(null);
    try {
      const result = await firstValueFrom(this.api.validate(connectionId, sql));
      this.validation.set(result);
      this.checkedSql.set(sql);
      this.errors.set([]);
    } catch (e) {
      this.showErrors(e);
    } finally {
      this.busy.set(null);
    }
  }

  async save(): Promise<void> {
    this.touched.set(true);
    const connectionId = this.targetConnection();
    if (!this.canSave() || !connectionId) return;
    this.busy.set('save');
    this.formError.set(null);
    const description = this.description().trim() || null;
    try {
      const current = this.view.value();
      if (current) {
        const saved = await firstValueFrom(this.api.update(current.id, { description, sql: this.sql() }));
        this.view.set(saved);
        this.toast.success(`“${saved.name}” saved.`);
      } else {
        const saved = await firstValueFrom(this.api.create({ connectionId, name: this.name(), description, sql: this.sql() }));
        this.toast.success(`“${saved.name}” created. It is in the catalog under easybi_virtual.`);
        void this.router.navigate(['/catalog/custom-sql', saved.id], { replaceUrl: true });
      }
      this.errors.set([]);
    } catch (e) {
      if (e instanceof ApiError && e.status === 409 && this.isNew()) {
        this.nameConflict.set(e.message || `This connection already has a custom SQL table named “${this.name()}”.`);
      } else {
        this.showErrors(e);
      }
    } finally {
      this.busy.set(null);
    }
  }

  async refresh(): Promise<void> {
    const current = this.view.value();
    if (!current || this.busy()) return;
    this.busy.set('refresh');
    try {
      const updated = await firstValueFrom(this.api.refresh(current.id, { silent: true }));
      this.view.set(updated);
      if (updated.status === 'OK') this.toast.success('The SQL ran and its columns did not change.', 'Refreshed');
      else if (updated.status === 'SOURCE_CHANGED') this.toast.warning('The columns changed. The catalog was updated.', 'Source changed');
      else this.toast.error(updated.lastError ?? 'The SQL failed.', 'Refresh failed');
    } catch (e) {
      this.toast.error(errorMessage(e), 'Could not refresh');
    } finally {
      this.busy.set(null);
    }
  }

  async remove(): Promise<void> {
    const current = this.view.value();
    if (!current || this.busy()) return;
    const ok = await this.dialogs.confirm({
      title: `Delete “${current.name}”?`,
      message: 'The custom SQL table is removed from the catalog. Policies attached to it are deleted with it.',
      confirmLabel: 'Delete',
      danger: true,
    });
    if (!ok) return;
    this.busy.set('delete');
    try {
      await firstValueFrom(this.api.delete(current.id, false, { silent: true }));
    } catch (e) {
      if (!(e instanceof ApiError && e.status === 409)) {
        this.busy.set(null);
        this.toast.error(errorMessage(e), 'Could not delete');
        return;
      }
      const force = await this.dialogs.confirm({
        title: `Datasets use “${current.name}”`,
        message: `${e.message} If you delete it anyway, those datasets and every report and dashboard built on them stop working until they are changed.`,
        confirmLabel: 'Delete anyway',
        danger: true,
      });
      if (!force) {
        this.busy.set(null);
        return;
      }
      try {
        await firstValueFrom(this.api.delete(current.id, true, { silent: true }));
      } catch (again) {
        this.busy.set(null);
        this.toast.error(errorMessage(again), 'Could not delete');
        return;
      }
    }
    this.busy.set(null);
    this.toast.success(`“${current.name}” deleted.`);
    const back = this.backLink();
    void this.router.navigate(back.path, { queryParams: back.query });
  }

  private showErrors(e: unknown): void {
    const list = apiFieldErrors(e);
    const onSql = list.filter((x) => x.path === 'sql');
    const onName = list.find((x) => x.path === 'name');
    const other = list.filter((x) => !onSql.includes(x) && x !== onName);
    this.errors.set(onSql);
    if (onName && this.isNew()) this.nameConflict.set(onName.message);
    this.formError.set(other.length ? other.map((x) => x.message).join(' ') : null);
    this.validation.set(null);
    this.checkedSql.set(null);
    const at = onSql.find((x) => x.position !== null)?.position;
    if (at !== undefined && at !== null) setTimeout(() => this.editor()?.focusPosition(at));
  }

  protected isNotFound(error: unknown): boolean {
    return error instanceof ApiError && error.status === 404;
  }
}
