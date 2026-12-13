import { ChangeDetectionStrategy, Component, effect, inject, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { FormBuilder, FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MailFieldName, MailSettingsUpdate, MailSettingsView, MailTestResult, MailTls } from '@core/api/delivery-models';
import { MailApi } from '@core/api/mail-api.service';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { AgoPipe } from '@shared/pipes/format.pipes';

export type PasswordAction = 'KEEP' | 'CLEAR' | 'ENVIRONMENT';

export const TLS_LABELS: Record<MailTls, string> = {
  NONE: 'None (plain SMTP, for a local relay)',
  STARTTLS: 'STARTTLS (usually port 587)',
  SSL: 'SSL/TLS (usually port 465)',
};

/** The request for a save: blank fields use the environment; the password only when typed or changed. */
export function toUpdate(
  form: { host: string; port: string; username: string; from: string; tls: string },
  password: string,
  action: PasswordAction,
): MailSettingsUpdate {
  const blank = (v: string) => (v.trim() === '' ? null : v.trim());
  const port = blank(form.port);
  return {
    host: blank(form.host),
    port: port === null ? null : Number(port),
    username: blank(form.username),
    from: blank(form.from),
    tls: (blank(form.tls) as MailTls | null) ?? null,
    password: password === '' ? null : password,
    passwordAction: password === '' && action !== 'KEEP' ? action : null,
  };
}

/**
 * Admin → Email settings (/admin/mail-settings, platform administrators only): the SMTP server subscriptions and
 * alert emails go through. Values saved here override the environment (EASYBI_MAIL_*); blank fields use it. The
 * password is write-only. "Send test email" goes to the administrator's own address.
 */
@Component({
  selector: 'eb-mail-settings',
  imports: [ReactiveFormsModule, IconComponent, PageHeaderComponent, ErrorStateComponent, SkeletonComponent, SpinnerComponent, AgoPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './mail-settings.component.html',
  styleUrl: './mail-settings.component.scss',
})
export class MailSettingsComponent {
  private readonly api = inject(MailApi);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);

  protected readonly view = rxResource({ loader: () => this.api.get() });
  protected readonly tlsLabels = TLS_LABELS;
  protected readonly tlsModes: MailTls[] = ['STARTTLS', 'SSL', 'NONE'];
  protected readonly form = inject(FormBuilder).nonNullable.group({
    host: ['', Validators.maxLength(255)],
    port: ['', Validators.pattern(/^\d{0,5}$/)],
    username: ['', Validators.maxLength(320)],
    from: ['', Validators.maxLength(320)],
    tls: [''],
  });
  protected readonly password = new FormControl('', { nonNullable: true, validators: Validators.maxLength(500) });
  protected readonly replacingPassword = signal(false);
  protected readonly passwordAction = signal<PasswordAction>('KEEP');
  protected readonly saving = signal(false);
  protected readonly testing = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly testResult = signal<MailTestResult | null>(null);

  constructor() {
    effect(() => {
      const v = this.view.value();
      if (v) untracked(() => this.fill(v));
    });
  }

  private fill(v: MailSettingsView): void {
    const value = (name: MailFieldName) => {
      const saved = v.fields[name]?.value;
      return saved === null || saved === undefined ? '' : String(saved);
    };
    this.form.reset({ host: value('host'), port: value('port'), username: value('username'), from: value('from'), tls: value('tls') });
    this.password.reset('');
    this.replacingPassword.set(false);
    this.passwordAction.set('KEEP');
  }

  /** "Environment: smtp.example.com" or "Environment: not set". */
  protected environment(v: MailSettingsView, name: MailFieldName): string {
    const env = v.fields[name]?.environment;
    return env === null || env === undefined || env === '' ? 'not set' : String(env);
  }

  protected source(v: MailSettingsView, name: MailFieldName): string {
    return v.fields[name]?.source === 'UI' ? 'App' : 'Env';
  }

  setPasswordAction(action: PasswordAction): void {
    this.passwordAction.set(action);
    this.replacingPassword.set(false);
    this.password.reset('');
  }

  save(): void {
    if (this.form.invalid || this.password.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.saving.set(true);
    this.error.set(null);
    this.api.save(toUpdate(this.form.getRawValue(), this.password.value, this.passwordAction())).subscribe({
      next: (saved) => {
        this.saving.set(false);
        this.view.set(saved);
        this.toast.success(saved.effective.enabled ? 'Email settings saved. Email is on.' : 'Email settings saved. Email is off: no host is set.');
      },
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }

  async reset(): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: 'Reset to the environment?',
      message: 'Everything saved here, including the password, is forgotten. The EASYBI_MAIL_* settings of the server apply again.',
      confirmLabel: 'Reset',
    });
    if (!ok) return;
    this.api.reset().subscribe({
      next: (view) => {
        this.view.set(view);
        this.toast.success('Email settings reset to the environment.');
      },
      error: (e: unknown) => this.error.set(errorMessage(e)),
    });
  }

  test(): void {
    this.testing.set(true);
    this.testResult.set(null);
    this.error.set(null);
    this.api.test().subscribe({
      next: (result) => {
        this.testing.set(false);
        this.testResult.set(result);
      },
      error: (e: unknown) => {
        this.testing.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
