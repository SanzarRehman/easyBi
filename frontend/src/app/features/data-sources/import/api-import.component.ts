import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ImportPreview, ImportRun, ScheduleRequest } from '@core/api/connection-models';
import { errorMessage } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { ConnectorIconComponent } from '../connector-icon.component';
import { sanitizeName } from '../connector-meta';
import { DynamicFormComponent } from '../dynamic-form/dynamic-form.component';
import { FormValues, initialValues, toPayload, validate } from '../dynamic-form/field-rules';
import { WizardStepsComponent } from '../wizard/wizard-steps.component';
import { ColumnEditorComponent } from './column-editor.component';
import { ColumnEdit, columnErrors, columnRequests, editsFrom, tableNameError } from './import-state';
import { PreviewTableComponent } from './preview-table.component';
import { RunProgressComponent } from './run-progress.component';
import { MANUAL_SCHEDULE, ScheduleEditorComponent, normalizeSchedule, scheduleError } from './schedule-editor.component';

/** "/v2/orders?x=1" → "orders"; null when nothing usable is left. */
export function tableNameFromPath(path: string): string | null {
  const segment = path.split('?')[0].split('/').filter(Boolean).pop() ?? '';
  return sanitizeName(segment) || null;
}

/**
 * A table name from a remote import's request: the API path's last segment, else the table (BigQuery, Athena) or tab
 * name (Google Sheets); null when none is usable.
 */
export function tableNameFromRequest(request: Record<string, unknown>): string | null {
  const text = (key: string) => (typeof request[key] === 'string' ? (request[key] as string) : '');
  return tableNameFromPath(text('path')) ?? (sanitizeName(text('table')) || sanitizeName(text('sheet')) || null);
}

/**
 * REST API import (also Google Sheets, BigQuery and Athena, whose table fields describe the table to read): the request (path, method, query, records path, pagination…) from the type's table fields,
 * Preview (inferred columns and sample rows), column overrides, table name and refresh schedule, Import; the run is
 * followed until it finishes.
 */
@Component({
  selector: 'eb-api-import',
  imports: [
    RouterLink,
    IconComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    ConnectorIconComponent,
    DynamicFormComponent,
    WizardStepsComponent,
    ColumnEditorComponent,
    PreviewTableComponent,
    RunProgressComponent,
    ScheduleEditorComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './api-import.component.html',
  styleUrl: './file-import.component.scss',
})
export class ApiImportComponent {
  private readonly api = inject(ConnectionApi);
  private readonly breadcrumbs = inject(BreadcrumbService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly id = input.required<number, unknown>({ transform: (v: unknown) => Number(v) });
  readonly wizard = input<string | undefined>(undefined);

  protected readonly connection = rxResource({ request: () => this.id(), loader: ({ request }) => this.api.get(request) });
  protected readonly types = rxResource({ loader: () => this.api.types() });
  protected readonly connector = computed(() => this.types.value()?.find((t) => t.type === this.connection.value()?.type) ?? null);
  protected readonly fields = computed(() => (this.connector()?.tableFields ?? []).filter((f) => f.kind !== 'file'));
  protected readonly schedulable = computed(() => !!this.connector()?.capabilities.includes('REFRESH_SCHEDULE'));
  protected readonly baseUrl = computed(() => String(this.connection.value()?.config['baseUrl'] ?? ''));
  /** A REST API (requests to an endpoint) rather than a table of Google Sheets, BigQuery or Athena. */
  protected readonly rest = computed(() => this.connection.value()?.type === 'REST_API');

  protected readonly request = signal<FormValues>({});
  protected readonly showErrors = signal(false);
  protected readonly requestErrors = computed(() => validate(this.fields(), this.request()));
  protected readonly previewing = signal(false);
  protected readonly preview = signal<ImportPreview | null>(null);
  protected readonly previewError = signal<string | null>(null);
  /** The request changed after the last preview. */
  protected readonly stale = signal(false);
  protected readonly edits = signal<ColumnEdit[]>([]);
  protected readonly columnCheck = computed(() => columnErrors(this.edits()));
  protected readonly tableName = signal('');
  protected readonly tableError = computed(() => tableNameError(this.tableName()));
  protected readonly schedule = signal<ScheduleRequest>(MANUAL_SCHEDULE);
  protected readonly importing = signal(false);
  protected readonly importError = signal<string | null>(null);
  protected readonly run = signal<ImportRun | null>(null);

  private ready = false;

  constructor() {
    effect(() => {
      const fields = this.fields();
      if (!fields.length || this.ready) return;
      this.ready = true;
      untracked(() => this.request.set(initialValues(fields)));
    });
    effect(() => {
      const c = this.connection.value();
      untracked(() =>
        this.breadcrumbs.set([
          { label: 'Connections', url: '/data/connections' },
          { label: c?.name ?? 'Connection', url: c ? `/data/connections/${c.id}` : null },
          { label: 'Import', url: null },
        ]),
      );
    });
  }

  requestChanged(values: FormValues): void {
    this.request.set(values);
    if (this.preview()) this.stale.set(true);
  }

  previewNow(): void {
    if (this.previewing()) return;
    if (Object.keys(this.requestErrors()).length) {
      this.showErrors.set(true);
      this.focus('[aria-invalid="true"]');
      return;
    }
    this.previewing.set(true);
    this.previewError.set(null);
    this.api.apiPreview(this.id(), toPayload(this.fields(), this.request()).config).subscribe({
      next: (preview) => {
        this.previewing.set(false);
        this.stale.set(false);
        this.preview.set(preview);
        this.edits.update((previous) => editsFrom(preview.columns, previous));
        if (!this.tableName()) this.tableName.set(tableNameFromRequest(this.request()) ?? (this.rest() ? 'api_data' : 'imported_data'));
      },
      error: (e: unknown) => {
        this.previewing.set(false);
        this.previewError.set(errorMessage(e));
      },
    });
  }

  start(): void {
    const preview = this.preview();
    if (!preview || this.importing()) return;
    this.showErrors.set(true);
    const s = this.schedule();
    if (this.tableError() || this.columnCheck().general || Object.keys(this.columnCheck().byColumn).length || (this.schedulable() && scheduleError(s))) {
      this.focus('[aria-invalid="true"]');
      return;
    }
    this.importing.set(true);
    this.importError.set(null);
    this.api
      .apiImport(this.id(), {
        tableName: this.tableName().trim(),
        request: toPayload(this.fields(), this.request()).config,
        columns: columnRequests(preview.columns, this.edits()),
        schedule: this.schedulable() ? normalizeSchedule(s) : null,
      })
      .subscribe({
        next: (run) => {
          this.importing.set(false);
          this.run.set(run);
        },
        error: (e: unknown) => {
          this.importing.set(false);
          this.importError.set(errorMessage(e));
        },
      });
  }

  retry(): void {
    this.run.set(null);
  }

  /** Another table from the same API. */
  another(): void {
    this.run.set(null);
    this.preview.set(null);
    this.edits.set([]);
    this.tableName.set('');
    this.schedule.set(MANUAL_SCHEDULE);
    this.showErrors.set(false);
  }

  private focus(selector: string): void {
    setTimeout(() => this.host.nativeElement.querySelector<HTMLElement>(selector)?.focus());
  }
}
