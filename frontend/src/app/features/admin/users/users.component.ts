import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { UserView } from '@core/api/models';
import { UsersApi } from '@core/api/users-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ROLE_LABELS } from '@core/auth/roles';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { UserDialogComponent, UserDialogData } from './user-dialog.component';
import { UserEmailDialogComponent, UserEmailDialogData } from '../mail/user-email-dialog.component';

/**
 * User administration. With Keycloak (OIDC) accounts, passwords and roles are managed there; EasyBI can only
 * enable or disable access, so those actions are shown disabled with the reason.
 */
@Component({
  selector: 'eb-users',
  imports: [IconComponent, PageHeaderComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './users.component.html',
  styleUrl: './users.component.scss',
})
export class UsersComponent {
  private readonly api = inject(UsersApi);
  private readonly auth = inject(AuthService);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);

  protected readonly users = rxResource({ loader: () => this.api.list() });
  protected readonly managedExternally = computed(() => this.auth.isOidc());
  protected readonly me = computed(() => this.auth.user()?.id ?? null);
  protected readonly filter = signal('');
  protected readonly pending = signal<number | null>(null);
  protected readonly labels = ROLE_LABELS;
  protected readonly shown = computed(() => {
    const q = this.filter().trim().toLowerCase();
    const list = [...(this.users.value() ?? [])].sort((a, b) => a.username.localeCompare(b.username));
    return q ? list.filter((u) => u.username.toLowerCase().includes(q) || (u.displayName ?? '').toLowerCase().includes(q)) : list;
  });
  protected readonly counts = computed(() => {
    const list = this.users.value() ?? [];
    return { total: list.length, disabled: list.filter((u) => !u.enabled).length };
  });

  async setEnabled(user: UserView, enabled: boolean): Promise<void> {
    if (!enabled) {
      const ok = await this.dialogs.confirm({
        title: `Disable ${user.displayName || user.username}?`,
        message: 'They will be signed out of EasyBI and cannot sign in until enabled again.',
        confirmLabel: 'Disable',
        danger: true,
      });
      if (!ok) {
        this.users.reload();
        return;
      }
    }
    this.pending.set(user.id);
    this.api.setEnabled(user.id, enabled).subscribe({
      next: () => {
        this.pending.set(null);
        this.toast.success(`${user.username} ${enabled ? 'enabled' : 'disabled'}.`);
        this.users.reload();
      },
      error: () => {
        this.pending.set(null);
        this.users.reload();
      },
    });
  }

  open(data: UserDialogData): void {
    this.dialogs
      .open<boolean>(UserDialogComponent, data, { width: '520px' })
      .closed.subscribe((saved) => {
        if (saved) {
          this.toast.success(data.mode === 'create' ? 'User created.' : data.mode === 'roles' ? 'Roles saved.' : 'Password changed.');
          this.users.reload();
        }
      });
  }

  /** The address subscriptions and alert emails go to (blank: the identity provider's). */
  setEmail(user: UserView): void {
    this.dialogs
      .open<boolean, UserEmailDialogData>(UserEmailDialogComponent, { user }, { width: '480px' })
      .closed.subscribe((saved) => saved && this.toast.success(`Email address of ${user.username} saved.`));
  }
}
