import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { AiSettingsApi } from '@core/api/ai-settings-api.service';
import {
  AiChannelSettings,
  AiKeyAction,
  AiSettingsFieldName,
  AiSettingsSaveResult,
  AiSettingsView,
  AiTestKind,
  AiTestResult,
} from '@core/api/ai-settings-models';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { AgoPipe } from '@shared/pipes/format.pipes';
import { firstValueFrom } from 'rxjs';
import { ChannelFormValue, LIMITS, PROVIDER_LABELS, embeddingModelChanging, enabledMode, environmentHint, formValueOf, toUpdate } from './ai-settings-form';

const TEXT = (max: number) => new FormControl('', { nonNullable: true, validators: [Validators.maxLength(max)] });
const NUMBER = (min: number, max: number) => new FormControl<number | null>(null, [Validators.min(min), Validators.max(max)]);

/**
 * One AI channel's settings on Admin → AI settings: on/off (metadata: "Same as interactive"), provider, base URL,
 * a write-only API key, models, and advanced settings collapsed. Blank fields use the environment. Save applies at
 * once; Reset forgets what was saved in the app; Test connection sends one tiny request with the saved settings.
 */
@Component({
  selector: 'eb-ai-channel-settings',
  imports: [ReactiveFormsModule, NgTemplateOutlet, IconComponent, SpinnerComponent, AgoPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './ai-channel-settings.component.html',
  styleUrl: './ai-channel-settings.component.scss',
})
export class AiChannelSettingsComponent {
  private readonly api = inject(AiSettingsApi);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);

  readonly channel = input.required<AiChannelSettings>();
  readonly options = input.required<AiSettingsView>();
  /** After a save or reset: the new settings of both channels. */
  readonly saved = output<AiSettingsSaveResult>();

  protected readonly form = new FormGroup({
    enabled: new FormControl('', { nonNullable: true }),
    provider: new FormControl('', { nonNullable: true }),
    baseUrl: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(500), Validators.pattern(/^\s*(https?:\/\/\S+)?\s*$/i)] }),
    model: TEXT(200),
    embeddingModel: TEXT(200),
    timeoutSeconds: NUMBER(LIMITS.timeoutSeconds.min, LIMITS.timeoutSeconds.max),
    maxOutputTokens: NUMBER(LIMITS.maxOutputTokens.min, LIMITS.maxOutputTokens.max),
    temperature: TEXT(10),
    tokenLimitParam: new FormControl('', { nonNullable: true }),
    responseFormat: new FormControl('', { nonNullable: true }),
    rateLimitPerMinute: NUMBER(LIMITS.rateLimitPerMinute.min, LIMITS.rateLimitPerMinute.max),
    geminiApiVersion: TEXT(30),
    geminiApiRevision: TEXT(40),
    geminiThinkingLevel: new FormControl('', { nonNullable: true }),
  });
  protected readonly newKey = new FormControl('', { nonNullable: true, validators: [Validators.maxLength(500)] });
  protected readonly replacingKey = signal(false);
  protected readonly keyAction = signal<AiKeyAction>('KEEP');
  protected readonly saving = signal(false);
  protected readonly resetting = signal(false);
  protected readonly testing = signal<AiTestKind | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly testResult = signal<AiTestResult | null>(null);
  /** Bumped on every form change, so computed values follow the form. */
  private readonly changes = signal(0);

  protected readonly providerLabels = PROVIDER_LABELS;
  protected readonly hint = environmentHint;
  protected readonly isMetadata = computed(() => this.channel().channel === 'METADATA');
  protected readonly title = computed(() => (this.isMetadata() ? 'Metadata' : 'Interactive'));
  protected readonly headingId = computed(() => `ai-channel-${this.channel().channel.toLowerCase()}`);
  protected readonly mode = computed(() => {
    this.changes();
    return enabledMode(this.channel(), this.form.getRawValue());
  });
  protected readonly shared = computed(() => this.isMetadata() && this.mode() === 'SHARED');
  protected readonly embeddingChanging = computed(() => {
    this.changes();
    return embeddingModelChanging(this.channel(), this.form.getRawValue());
  });
  protected readonly dirty = computed(() => {
    this.changes();
    return this.form.dirty || this.keyAction() !== 'KEEP' || this.newKey.value.trim() !== '';
  });

  constructor() {
    const sub = this.form.valueChanges.subscribe(() => this.changes.update((n) => n + 1));
    const keySub = this.newKey.valueChanges.subscribe(() => this.changes.update((n) => n + 1));
    inject(DestroyRef).onDestroy(() => {
      sub.unsubscribe();
      keySub.unsubscribe();
    });
    effect(() => {
      const channel = this.channel();
      untracked(() => this.load(channel));
    });
  }

  /** Where a setting comes from now (as saved, not as edited). */
  protected source(name: AiSettingsFieldName): 'UI' | 'ENVIRONMENT' {
    return this.channel().fields[name]?.source ?? 'ENVIRONMENT';
  }

  protected environmentEnabledLabel(): string {
    const env = this.channel().fields.enabled.environment;
    return env === 'ON' ? 'On' : env === 'SHARED' ? 'Same as interactive' : 'Off';
  }

  protected setShared(shared: boolean): void {
    const env = this.channel().fields.enabled.environment;
    // Back to the environment's own state when it matches, otherwise an explicit choice.
    const next = shared ? (env === 'SHARED' ? '' : 'SHARED') : env !== 'SHARED' && env ? '' : 'ON';
    this.form.controls.enabled.setValue(next);
    this.form.controls.enabled.markAsDirty();
  }

  protected setKeyAction(action: AiKeyAction): void {
    this.keyAction.set(action);
    this.replacingKey.set(false);
    this.newKey.setValue('');
  }

  protected cancelReplace(): void {
    this.replacingKey.set(false);
    this.newKey.setValue('');
  }

  async save(): Promise<void> {
    if (this.saving() || this.form.invalid || this.newKey.invalid) return;
    const value: ChannelFormValue = this.form.getRawValue();
    if (this.embeddingChanging()) {
      const ok = await this.dialogs.confirm({
        title: 'Change the embedding model?',
        message:
          'Embeddings made with another model cannot be compared. After this change Ask ignores the stored embeddings (status "Reindex required") and uses keyword search only, until you rebuild them on Search & embeddings.',
        confirmLabel: 'Save and change',
      });
      if (!ok) return;
    }
    this.saving.set(true);
    this.error.set(null);
    try {
      const result = await firstValueFrom(this.api.save(this.channel().channel, toUpdate(value, this.newKey.value, this.keyAction())));
      this.toast.success('Applied now; no restart needed.', `${this.title()} AI settings saved`);
      this.saved.emit(result);
    } catch (e) {
      this.error.set(errorMessage(e));
    } finally {
      this.saving.set(false);
    }
  }

  async reset(): Promise<void> {
    if (this.resetting()) return;
    const ok = await this.dialogs.confirm({
      title: 'Reset to environment defaults?',
      message: `Everything saved in the app for the ${this.title().toLowerCase()} channel, including its API key, is removed. The server's environment settings (deploy/.env) apply again at once.`,
      confirmLabel: 'Reset',
      danger: true,
    });
    if (!ok) return;
    this.resetting.set(true);
    this.error.set(null);
    try {
      const result = await firstValueFrom(this.api.reset(this.channel().channel));
      this.toast.success('The environment settings apply again.', `${this.title()} AI settings reset`);
      this.saved.emit(result);
    } catch (e) {
      this.error.set(errorMessage(e));
    } finally {
      this.resetting.set(false);
    }
  }

  async test(kind: AiTestKind): Promise<void> {
    if (this.testing()) return;
    this.testing.set(kind);
    this.testResult.set(null);
    try {
      this.testResult.set(await firstValueFrom(this.api.test(this.channel().channel, kind)));
    } catch (e) {
      this.testResult.set({ ok: false, channel: this.channel().channel, kind, provider: null, model: null, millis: 0, message: errorMessage(e) });
    } finally {
      this.testing.set(null);
    }
  }

  private load(channel: AiChannelSettings): void {
    this.form.reset(formValueOf(channel));
    this.form.markAsPristine();
    this.newKey.setValue('');
    this.replacingKey.set(false);
    this.keyAction.set('KEEP');
    this.error.set(null);
    this.changes.update((n) => n + 1);
  }
}
