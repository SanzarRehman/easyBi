import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { UserView } from '@core/api/models';
import { MailApi } from '@core/api/mail-api.service';
import { errorMessage } from '@core/http/api-error';
import { SpinnerComponent } from '@shared/components/states/spinner.component';

export interface UserEmailDialogData {
  user: Pick<UserView, 'id' | 'username' | 'displayName'>;
}

/**
 * Sets the address EasyBI emails a user at (subscriptions, alerts). Blank clears it, so the identity provider's
 * address applies again. Addresses are never shown back. Closes with true after a save.
 */
@Component({
  selector: 'eb-user-email-dialog',
  imports: [ReactiveFormsModule, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form class="eb-dialog" [formGroup]="form" (ngSubmit)="save()" novalidate aria-labelledby="user-email-title">
      <div class="eb-dialog__header">
        <h2 id="user-email-title">Email address of {{ data.user.displayName || data.user.username }}</h2>
      </div>
      <div class="eb-dialog__body eb-stack">
        <div class="eb-field">
          <label for="user-email">Email address</label>
          <input id="user-email" class="eb-input" type="email" formControlName="email" autocomplete="off" placeholder="ana@example.com" [attr.aria-invalid]="email.invalid && email.touched" />
          <span class="eb-field__hint">Used for subscriptions and alert emails. Leave blank to use the address from the identity provider, if any. Saved addresses are not shown again.</span>
          @if (email.invalid && email.touched) {
            <span class="eb-field__error">Enter one email address.</span>
          }
        </div>
        @if (error()) {
          <p class="eb-banner eb-banner--danger" role="alert">{{ error() }}</p>
        }
      </div>
      <div class="eb-dialog__footer">
        <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
        <button type="submit" class="eb-btn eb-btn--primary" [disabled]="saving()" data-test="save-email">
          @if (saving()) {
            <eb-spinner [size]="12" />
          }
          Save
        </button>
      </div>
    </form>
  `,
  styles: `
    :host {
      display: flex;
      width: 100%;
    }
  `,
})
export class UserEmailDialogComponent {
  protected readonly ref = inject<DialogRef<boolean>>(DialogRef);
  protected readonly data = inject<UserEmailDialogData>(DIALOG_DATA);
  private readonly api = inject(MailApi);
  protected readonly email = new FormControl('', { nonNullable: true, validators: [Validators.email, Validators.maxLength(320)] });
  protected readonly form = new FormGroup({ email: this.email });
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);

  save(): void {
    this.email.markAsTouched();
    if (this.email.invalid) return;
    const value = this.email.value.trim();
    this.saving.set(true);
    this.error.set(null);
    this.api.setUserEmail(this.data.user.id, value === '' ? null : value, { silent: true }).subscribe({
      next: () => {
        this.saving.set(false);
        this.ref.close(true);
      },
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
