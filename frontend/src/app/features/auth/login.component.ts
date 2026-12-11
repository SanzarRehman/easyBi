import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { AuthService } from '@core/auth/auth.service';
import { errorMessage } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { LogoComponent } from '@shared/components/logo/logo.component';

function safeReturnUrl(url: string | null | undefined): string | null {
  return url && url.startsWith('/') && !url.startsWith('//') && !url.startsWith('/login') ? url : null;
}

/**
 * Sign-in, split layout: the form on the left, a brand hero with floating product cards (HTML/CSS, decorative,
 * still when reduced motion is asked for) on the right. OIDC: one button, full-page redirect to Keycloak (the
 * backend sends refusals back as ?error=). LOCAL: username / password form.
 */
@Component({
  selector: 'eb-login',
  imports: [ReactiveFormsModule, IconComponent, SpinnerComponent, LogoComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './login.component.html',
  styleUrl: './login.component.scss',
})
export class LoginComponent {
  protected readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly fb = inject(FormBuilder);

  /** Query parameters (component input binding). */
  readonly error = input<string | undefined>();
  readonly returnUrl = input<string | undefined>();
  readonly reason = input<string | undefined>();

  /** Heights of the decorative bar chart in the hero (percent). */
  protected readonly bars = [38, 52, 44, 63, 58, 72, 66, 90];
  protected readonly busy = signal(false);
  protected readonly formError = signal<string | null>(null);
  protected readonly retrying = signal(false);
  protected readonly mode = computed(() => this.auth.config()?.mode ?? null);

  protected readonly form = this.fb.nonNullable.group({
    username: ['', [Validators.required, Validators.maxLength(100)]],
    password: ['', [Validators.required, Validators.maxLength(128)]],
  });

  signInWithProvider(): void {
    this.busy.set(true);
    try {
      this.auth.startOidcLogin(safeReturnUrl(this.returnUrl()));
    } catch (e) {
      this.busy.set(false);
      this.formError.set(errorMessage(e));
    }
  }

  async signInLocal(): Promise<void> {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.busy.set(true);
    this.formError.set(null);
    const { username, password } = this.form.getRawValue();
    try {
      await this.auth.loginLocal(username.trim(), password);
      await this.router.navigateByUrl(safeReturnUrl(this.returnUrl()) ?? '/');
    } catch (e) {
      this.formError.set(errorMessage(e));
      this.form.controls.password.reset();
    } finally {
      this.busy.set(false);
    }
  }

  async retry(): Promise<void> {
    this.retrying.set(true);
    await this.auth.bootstrap();
    this.retrying.set(false);
    if (this.auth.isAuthenticated()) {
      await this.router.navigateByUrl(safeReturnUrl(this.returnUrl()) ?? '/');
    }
  }
}
