import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Role, UserView } from '@core/api/models';
import { UsersApi } from '@core/api/users-api.service';
import { errorMessage } from '@core/http/api-error';
import { RoleSelectComponent } from '@shared/components/role-select/role-select.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Observable } from 'rxjs';

export type UserDialogData = { mode: 'create' } | { mode: 'roles'; user: UserView } | { mode: 'password'; user: UserView };

/** Local accounts only (LOCAL sign-in mode): create a user, change roles, reset a password. Closes with true on save. */
@Component({
  selector: 'eb-user-dialog',
  imports: [ReactiveFormsModule, RoleSelectComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" [formGroup]="form" (ngSubmit)="save()" novalidate aria-labelledby="user-dialog-title">
    <div class="eb-dialog__header">
      <h2 id="user-dialog-title">
        @switch (data.mode) {
          @case ('create') { New user }
          @case ('roles') { Roles of {{ userName }} }
          @case ('password') { New password for {{ userName }} }
        }
      </h2>
    </div>
    <div class="eb-dialog__body eb-stack">
      @if (data.mode === 'create') {
        <div class="eb-field">
          <label for="u-username">Username</label>
          <input id="u-username" class="eb-input" formControlName="username" autocomplete="off" maxlength="100" />
        </div>
        <div class="eb-field">
          <label for="u-display">Display name <span class="eb-subtle">(optional)</span></label>
          <input id="u-display" class="eb-input" formControlName="displayName" maxlength="200" />
        </div>
      }
      @if (data.mode !== 'roles') {
        <div class="eb-field">
          <label for="u-password">Password</label>
          <input id="u-password" class="eb-input" type="password" formControlName="password" autocomplete="new-password" maxlength="128" />
          <span class="eb-field__hint">At least 12 characters.</span>
        </div>
      }
      @if (data.mode !== 'password') {
        <eb-role-select [(value)]="roles" legend="Roles" hint="Choose at least one." />
      }
      @if (error()) {
        <p class="eb-field__error" role="alert">{{ error() }}</p>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close(false)">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="saving()">
        @if (saving()) {
          <eb-spinner [size]="12" />
        }
        Save
      </button>
    </div>
  </form>`,
})
export class UserDialogComponent {
  protected readonly data = inject<UserDialogData>(DIALOG_DATA);
  protected readonly ref = inject<DialogRef<boolean>>(DialogRef);
  private readonly api = inject(UsersApi);
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly roles = signal<Role[]>(this.data.mode === 'roles' ? [...this.data.user.roles] : ['VIEWER']);
  protected readonly userName = this.data.mode === 'create' ? '' : this.data.user.displayName || this.data.user.username;
  protected readonly form = inject(FormBuilder).nonNullable.group({
    username: ['', this.data.mode === 'create' ? [Validators.required, Validators.maxLength(100)] : []],
    displayName: [''],
    password: ['', this.data.mode !== 'roles' ? [Validators.required, Validators.minLength(12), Validators.maxLength(128)] : []],
  });

  save(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      this.error.set(this.data.mode === 'roles' ? null : 'Fill in the required fields (password: at least 12 characters).');
      return;
    }
    if (this.data.mode !== 'password' && this.roles().length === 0) {
      this.error.set('Choose at least one role.');
      return;
    }
    const { username, displayName, password } = this.form.getRawValue();
    let call: Observable<unknown>;
    switch (this.data.mode) {
      case 'create':
        call = this.api.create({ username: username.trim(), displayName: displayName.trim() || null, password, roles: this.roles() }, { silent: true });
        break;
      case 'roles':
        call = this.api.setRoles(this.data.user.id, this.roles(), { silent: true });
        break;
      case 'password':
        call = this.api.resetPassword(this.data.user.id, password, { silent: true });
        break;
    }
    this.saving.set(true);
    this.error.set(null);
    call.subscribe({
      next: () => this.ref.close(true),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
