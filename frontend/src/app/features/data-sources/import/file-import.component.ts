import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ImportPreview, ImportRun, UploadView } from '@core/api/connection-models';
import { ApiError, errorMessage } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { BytesPipe } from '@shared/pipes/format.pipes';
import { Subject, Subscription, debounceTime, switchMap, catchError, of, map } from 'rxjs';
import { ConnectorIconComponent } from '../connector-icon.component';
import { suggestTableName } from '../connector-meta';
import { DynamicFormComponent } from '../dynamic-form/dynamic-form.component';
import { FormValues, initialValues, toPayload, validate } from '../dynamic-form/field-rules';
import { WizardStepsComponent } from '../wizard/wizard-steps.component';
import { ColumnEditorComponent } from './column-editor.component';
import { ColumnEdit, columnErrors, columnRequests, editsFrom, isLegacyExcel, percent, tableNameError, uploadErrorMessage } from './import-state';
import { PreviewTableComponent } from './preview-table.component';
import { RunProgressComponent } from './run-progress.component';

const PREVIEW_DEBOUNCE_MS = 400;

function toId(value: unknown): number {
  return Number(value);
}

/**
 * CSV / Excel import: drop or pick a file (upload with progress), check the preview, adjust parse options (each
 * change re-runs the preview), rename, retype or skip columns, name the table and import; the run is followed until
 * it finishes. `?table=` pre-fills the table name ("Upload new version"), `?wizard=1` shows the Get data steps.
 */
@Component({
  selector: 'eb-file-import',
  imports: [
    RouterLink,
    IconComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    BytesPipe,
    ConnectorIconComponent,
    DynamicFormComponent,
    WizardStepsComponent,
    ColumnEditorComponent,
    PreviewTableComponent,
    RunProgressComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './file-import.component.html',
  styleUrl: './file-import.component.scss',
})
export class FileImportComponent {
  private readonly api = inject(ConnectionApi);
  private readonly breadcrumbs = inject(BreadcrumbService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly destroyRef = inject(DestroyRef);

  readonly id = input.required<number, unknown>({ transform: toId });
  readonly wizard = input<string | undefined>(undefined);
  readonly table = input<string | undefined>(undefined);

  protected readonly connection = rxResource({ request: () => this.id(), loader: ({ request }) => this.api.get(request) });
  protected readonly types = rxResource({ loader: () => this.api.types() });
  protected readonly connector = computed(() => this.types.value()?.find((t) => t.type === this.connection.value()?.type) ?? null);
  protected readonly excel = computed(() => this.connection.value()?.type === 'EXCEL');
  private readonly fileField = computed(() => this.connector()?.tableFields.find((f) => f.kind === 'file') ?? null);
  protected readonly accept = computed(() => (this.fileField()?.help ?? '').match(/\.[a-z0-9]{2,5}\b/gi)?.join(',') ?? (this.excel() ? '.xlsx' : '.csv,.tsv,.txt'));
  /** Parse options: the table fields except the file itself (and the sheet, which gets a picker once sheets are known). */
  protected readonly optionFields = computed(() =>
    (this.connector()?.tableFields ?? []).filter((f) => f.kind !== 'file' && !(f.name === 'sheet' && this.upload()?.sheets?.length)),
  );
  private readonly allOptionFields = computed(() => (this.connector()?.tableFields ?? []).filter((f) => f.kind !== 'file'));

  protected readonly dragging = signal(false);
  protected readonly file = signal<File | null>(null);
  protected readonly progress = signal<number | null>(null);
  protected readonly uploading = signal(false);
  protected readonly uploadError = signal<string | null>(null);
  protected readonly upload = signal<UploadView | null>(null);
  protected readonly preview = signal<ImportPreview | null>(null);
  protected readonly previewError = signal<string | null>(null);
  protected readonly previewing = signal(false);
  protected readonly options = signal<FormValues>({});
  protected readonly edits = signal<ColumnEdit[]>([]);
  protected readonly tableName = signal('');
  protected readonly showErrors = signal(false);
  protected readonly importing = signal(false);
  protected readonly importError = signal<string | null>(null);
  protected readonly run = signal<ImportRun | null>(null);

  protected readonly optionErrors = computed(() => validate(this.allOptionFields(), this.options()));
  protected readonly columnCheck = computed(() => columnErrors(this.edits()));
  protected readonly tableError = computed(() => tableNameError(this.tableName()));
  protected readonly detected = computed(() => {
    const d = this.preview()?.detected;
    if (!d) return null;
    const parts = Object.entries(d)
      .filter(([, v]) => v !== null && v !== undefined && v !== '')
      .map(([k, v]) => `${k} ${v === '\t' ? 'tab' : `“${v}”`}`);
    return parts.length ? parts.join(', ') : null;
  });

  private uploadSub: Subscription | null = null;
  private readonly previewRequests = new Subject<void>();
  private optionsReady = false;

  constructor() {
    effect(() => {
      const fields = this.allOptionFields();
      if (!fields.length || this.optionsReady) return;
      this.optionsReady = true;
      untracked(() => this.options.set(initialValues(fields)));
    });
    effect(() => {
      const c = this.connection.value();
      untracked(() =>
        this.breadcrumbs.set([
          { label: 'Connections', url: '/data/connections' },
          { label: c?.name ?? 'Connection', url: c ? `/data/connections/${c.id}` : null },
          { label: 'Upload', url: null },
        ]),
      );
    });
    this.previewRequests
      .pipe(
        debounceTime(PREVIEW_DEBOUNCE_MS),
        switchMap(() => {
          const upload = this.upload();
          if (!upload) return of(null);
          this.previewing.set(true);
          const options = toPayload(this.allOptionFields(), this.options()).config;
          return this.api.filePreview(this.id(), upload.uploadId, options).pipe(
            map((preview) => ({ preview, error: null as string | null })),
            catchError((e: unknown) => of({ preview: null, error: errorMessage(e) })),
          );
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((result) => {
        this.previewing.set(false);
        if (!result) return;
        this.previewError.set(result.error);
        if (result.preview) this.applyPreview(result.preview);
      });
    this.destroyRef.onDestroy(() => this.uploadSub?.unsubscribe());
  }

  // ---- choosing and uploading ----------------------------------------------------------------------------------

  protected onDragOver(event: DragEvent): void {
    event.preventDefault();
    this.dragging.set(true);
  }

  protected onDrop(event: DragEvent): void {
    event.preventDefault();
    this.dragging.set(false);
    const file = event.dataTransfer?.files?.[0];
    if (file) this.choose(file);
  }

  protected onPick(input: HTMLInputElement): void {
    const file = input.files?.[0];
    input.value = '';
    if (file) this.choose(file);
  }

  choose(file: File): void {
    this.reset();
    this.file.set(file);
    if (isLegacyExcel(file.name)) {
      this.uploadError.set(uploadErrorMessage(null, file.name));
      return;
    }
    this.uploading.set(true);
    this.progress.set(0);
    this.uploadSub = this.api.upload(this.id(), file).subscribe({
      next: (event) => {
        if (event.kind === 'progress') {
          this.progress.set(percent(event.loaded, event.total));
          return;
        }
        this.uploading.set(false);
        this.progress.set(100);
        this.received(event.upload);
      },
      error: (e: unknown) => {
        this.uploading.set(false);
        this.progress.set(null);
        this.uploadError.set(uploadErrorMessage(e, file.name));
      },
    });
  }

  cancelUpload(): void {
    this.uploadSub?.unsubscribe();
    this.reset();
  }

  /** Back to the drop zone (another file). */
  reset(): void {
    this.uploadSub?.unsubscribe();
    this.file.set(null);
    this.uploading.set(false);
    this.progress.set(null);
    this.uploadError.set(null);
    this.upload.set(null);
    this.preview.set(null);
    this.previewError.set(null);
    this.edits.set([]);
    this.run.set(null);
    this.importError.set(null);
    this.showErrors.set(false);
  }

  private received(upload: UploadView): void {
    this.upload.set(upload);
    this.previewError.set(upload.previewError);
    if (upload.sheets?.length && !this.sheet()) this.options.update((o) => ({ ...o, sheet: upload.sheets![0] }));
    if (upload.preview) this.applyPreview(upload.preview);
    if (!this.tableName()) this.tableName.set(this.table() || suggestTableName(upload.fileName));
    setTimeout(() => this.host.nativeElement.querySelector<HTMLElement>('#import-preview-heading')?.focus());
  }

  private applyPreview(preview: ImportPreview): void {
    this.preview.set(preview);
    this.edits.update((previous) => editsFrom(preview.columns, previous));
  }

  // ---- options -------------------------------------------------------------------------------------------------

  protected sheet(): string {
    const v = this.options()['sheet'];
    return typeof v === 'string' ? v : '';
  }

  pickSheet(sheet: string): void {
    this.optionsChanged({ ...this.options(), sheet });
  }

  /** Every option change re-reads the preview (debounced). */
  optionsChanged(values: FormValues): void {
    this.options.set(values);
    if (!Object.keys(this.optionErrors()).length) this.previewRequests.next();
  }

  // ---- import --------------------------------------------------------------------------------------------------

  start(): void {
    const upload = this.upload();
    if (!upload || this.importing()) return;
    this.showErrors.set(true);
    if (this.tableError() || this.columnCheck().general || Object.keys(this.columnCheck().byColumn).length || Object.keys(this.optionErrors()).length) {
      setTimeout(() => this.host.nativeElement.querySelector<HTMLElement>('[aria-invalid="true"], #import-columns-error')?.focus());
      return;
    }
    const preview = this.preview();
    this.importing.set(true);
    this.importError.set(null);
    this.api
      .fileImport(this.id(), upload.uploadId, {
        tableName: this.tableName().trim(),
        options: toPayload(this.allOptionFields(), this.options()).config,
        columns: preview ? columnRequests(preview.columns, this.edits()) : [],
      })
      .subscribe({
        next: (run) => {
          this.importing.set(false);
          this.run.set(run);
        },
        error: (e: unknown) => {
          this.importing.set(false);
          this.importError.set(
            e instanceof ApiError && e.status === 404 ? 'The uploaded file is no longer on the server (uploads expire after an hour). Upload it again.' : errorMessage(e),
          );
        },
      });
  }

  /** A failed run: back to the options and columns. */
  retry(): void {
    this.run.set(null);
  }
}
