import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectionView, ConnectorType, TestResult } from '@core/api/connection-models';
import { errorMessage } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { of } from 'rxjs';
import { ConnectorIconComponent } from '../connector-icon.component';
import { CATEGORY_LABELS, KEY_PATTERN, deriveKey, importKind, isLive } from '../connector-meta';
import { DynamicFormComponent } from '../dynamic-form/dynamic-form.component';
import { FormValues, SecretStates, initialValues, secretStates, toPayload, validate } from '../dynamic-form/field-rules';
import { TestResultComponent } from './test-result.component';
import { WizardStep, WizardStepsComponent } from './wizard-steps.component';

function optionalId(value: unknown): number | undefined {
  const n = Number(value);
  return value === undefined || value === null || value === '' || !Number.isFinite(n) ? undefined : n;
}

/**
 * New connection (`/data/connections/new/:type`) or edit (`/data/connections/:id/edit`): name and optional key,
 * the type's settings as a generic form, Test connection, Save. After saving a new connection the next step
 * follows: scan a live database, upload a file, or set up an API request.
 */
@Component({
  selector: 'eb-connection-wizard',
  imports: [
    RouterLink,
    IconComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    ConnectorIconComponent,
    DynamicFormComponent,
    TestResultComponent,
    WizardStepsComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './connection-wizard.component.html',
  styleUrl: './connection-wizard.component.scss',
})
export class ConnectionWizardComponent {
  private readonly api = inject(ConnectionApi);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly breadcrumbs = inject(BreadcrumbService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  /** Route parameter of a new connection. */
  readonly type = input<string | undefined>(undefined);
  /** Route parameter when editing. */
  readonly id = input<number | undefined, unknown>(undefined, { transform: optionalId });

  protected readonly types = rxResource({ loader: () => this.api.types() });
  protected readonly connection = rxResource<ConnectionView | null, number | null>({
    request: () => this.id() ?? null,
    loader: ({ request }) => (request === null ? of(null) : this.api.get(request)),
  });
  protected readonly editing = computed(() => this.id() !== undefined);
  protected readonly connector = computed<ConnectorType | null>(() => {
    const list = this.types.value();
    const typeId = this.editing() ? this.connection.value()?.type : this.type();
    return list?.find((t) => t.type === typeId) ?? null;
  });
  protected readonly loadError = computed(() => this.types.error() ?? this.connection.error() ?? null);
  protected readonly ready = computed(() => !!this.types.value() && (!this.editing() || !!this.connection.value()));
  /** The source configured on the server: only its name can change here. */
  protected readonly readOnly = computed(() => this.connection.value()?.editable === false);
  protected readonly fields = computed(() => this.connector()?.fields ?? []);
  protected readonly categoryLabels = CATEGORY_LABELS;

  protected readonly name = signal('');
  protected readonly key = signal('');
  protected readonly values = signal<FormValues>({});
  protected readonly secrets = signal<SecretStates>({});
  protected readonly showErrors = signal(false);
  protected readonly derivedKey = computed(() => this.key().trim() || deriveKey(this.name()));
  protected readonly errors = computed(() => (this.readOnly() ? {} : validate(this.fields(), this.values(), this.secrets())));
  protected readonly nameError = computed(() => {
    const name = this.name().trim();
    if (!name) return 'Give the connection a name.';
    return name.length > 120 ? 'Use at most 120 characters.' : null;
  });
  protected readonly keyError = computed(() => {
    const key = this.key().trim();
    return key && !KEY_PATTERN.test(key) ? 'Start with a letter; use only a-z, 0-9 and _ (max 40).' : null;
  });

  protected readonly testing = signal(false);
  protected readonly testResult = signal<TestResult | null>(null);
  protected readonly testError = signal<string | null>(null);
  protected readonly saving = signal(false);
  protected readonly saveError = signal<string | null>(null);
  /** A new live connection after saving: the "Load data" step offers a scan. */
  protected readonly saved = signal<ConnectionView | null>(null);
  protected readonly scanning = signal(false);
  protected readonly scanId = signal<number | null>(null);
  protected readonly scanError = signal<string | null>(null);
  protected readonly step = computed<WizardStep>(() => (this.saved() ? 'load' : 'connect'));
  protected readonly nextStep = computed(() => {
    const c = this.connector();
    if (!c) return null;
    const kind = importKind(c);
    return kind === 'file' ? 'Save, then upload a file' : kind === 'api' ? 'Save, then set up a request' : 'Save, then scan its tables';
  });

  private initialized = false;

  constructor() {
    effect(() => {
      const connector = this.connector();
      const connection = this.connection.value();
      if (!connector || this.initialized || (this.editing() && !connection)) return;
      untracked(() => this.init(connector, connection ?? null));
    });
    effect(() => {
      const connection = this.connection.value();
      const connector = this.connector();
      untracked(() =>
        this.breadcrumbs.set(
          connection
            ? [
                { label: 'Connections', url: '/data/connections' },
                { label: connection.name, url: `/data/connections/${connection.id}` },
                { label: 'Edit', url: null },
              ]
            : [
                { label: 'Get data', url: '/data/get' },
                { label: connector ? `New ${connector.displayName} connection` : 'New connection', url: null },
              ],
        ),
      );
    });
  }

  private init(connector: ConnectorType, connection: ConnectionView | null): void {
    this.initialized = true;
    this.name.set(connection?.name ?? '');
    this.values.set(initialValues(connector.fields, connection?.config ?? {}));
    this.secrets.set(secretStates(connector.fields, connection?.secretsSet ?? null));
  }

  /** Clears an earlier test result when settings change, so it never describes other settings. */
  protected changed(values: FormValues): void {
    this.values.set(values);
    this.testResult.set(null);
    this.testError.set(null);
  }

  test(): void {
    const connector = this.connector();
    if (!connector || this.testing()) return;
    const id = this.id();
    if (!this.readOnly() && Object.keys(this.errors()).length) {
      this.showErrors.set(true);
      this.focusFirstInvalid();
      return;
    }
    this.testing.set(true);
    this.testResult.set(null);
    this.testError.set(null);
    const payload = toPayload(this.fields(), this.values(), this.secrets());
    const call =
      this.readOnly() && id !== undefined
        ? this.api.testSaved(id)
        : this.api.test({ type: connector.type, config: payload.config, secrets: payload.secrets, connectionId: id ?? null });
    call.subscribe({
      next: (result) => {
        this.testing.set(false);
        this.testResult.set(result);
      },
      error: (e: unknown) => {
        this.testing.set(false);
        this.testError.set(errorMessage(e));
      },
    });
  }

  save(): void {
    const connector = this.connector();
    if (!connector || this.saving()) return;
    this.showErrors.set(true);
    if (this.nameError() || this.keyError() || Object.keys(this.errors()).length) {
      this.focusFirstInvalid();
      return;
    }
    this.saving.set(true);
    this.saveError.set(null);
    const payload = toPayload(this.fields(), this.values(), this.secrets());
    const name = this.name().trim();
    const id = this.id();
    const call =
      id === undefined
        ? this.api.create({ name, key: this.key().trim() || null, type: connector.type, config: payload.config, secrets: payload.secrets }, { silent: true })
        : this.api.update(
            id,
            this.readOnly()
              ? { name }
              : { name, config: payload.config, secrets: payload.secrets, ...(payload.clearSecrets.length ? { clearSecrets: payload.clearSecrets } : {}) },
            { silent: true },
          );
    call.subscribe({
      next: (saved) => this.afterSave(connector, saved),
      error: (e: unknown) => {
        this.saving.set(false);
        this.saveError.set(errorMessage(e));
        this.focus('#wizard-save-error');
      },
    });
  }

  private afterSave(connector: ConnectorType, saved: ConnectionView): void {
    this.saving.set(false);
    if (this.editing()) {
      this.toast.success(`“${saved.name}” saved.`);
      void this.router.navigate(['/data/connections', saved.id]);
      return;
    }
    const kind = importKind(connector);
    if (kind) {
      this.toast.success(`“${saved.name}” created.`);
      void this.router.navigate(['/data/connections', saved.id, kind === 'file' ? 'upload' : 'api-import'], { queryParams: { wizard: 1 } });
      return;
    }
    this.saved.set(saved);
    this.focus('#wizard-load-heading');
  }

  scanNow(): void {
    const saved = this.saved();
    if (!saved || this.scanning()) return;
    this.scanning.set(true);
    this.scanError.set(null);
    this.api.scan(saved.id, null, { silent: true }).subscribe({
      next: (jobId) => {
        this.scanning.set(false);
        this.scanId.set(jobId);
      },
      error: (e: unknown) => {
        this.scanning.set(false);
        this.scanError.set(errorMessage(e));
      },
    });
  }

  protected live(c: ConnectorType): boolean {
    return isLive(c);
  }

  private focusFirstInvalid(): void {
    this.focus('[aria-invalid="true"]');
  }

  private focus(selector: string): void {
    setTimeout(() => this.host.nativeElement.querySelector<HTMLElement>(selector)?.focus());
  }
}
