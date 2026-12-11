import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ConnectedPosition } from '@angular/cdk/overlay';
import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { AuthService } from '@core/auth/auth.service';
import { ROLE_LABELS } from '@core/auth/roles';
import { ThemeService } from '@core/theme/theme.service';
import { IconComponent } from '@shared/components/icon/icon.component';

/**
 * Avatar button with the user's name, roles, theme switch and sign-out. `rail` (bottom of the navigation rail):
 * avatar only, the menu opens to the right; `bar` (mobile top bar): avatar, menu below.
 */
@Component({
  selector: 'eb-user-menu',
  imports: [CdkMenuTrigger, CdkMenu, CdkMenuItem, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <button
      type="button"
      class="avatar-btn"
      [class.is-rail]="variant() === 'rail'"
      [cdkMenuTriggerFor]="menu"
      [cdkMenuPosition]="positions()"
      [attr.aria-label]="'Account menu for ' + name()"
    >
      <span class="avatar" aria-hidden="true">{{ initials() }}</span>
    </button>
    <ng-template #menu>
      <div class="eb-menu account" cdkMenu>
        <div class="head">
          <div class="name">{{ name() }}</div>
          <div class="eb-subtle">{{ auth.user()?.username }}</div>
          <div class="roles" aria-label="Your roles">
            @for (role of auth.roles(); track role) {
              <span class="eb-badge eb-badge--outline">{{ labels[role] }}</span>
            }
          </div>
        </div>
        <div class="eb-menu__sep"></div>
        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="theme.toggle()" data-test="theme-toggle">
          <eb-icon [name]="theme.theme() === 'light' ? 'moon' : 'sun'" />
          {{ theme.theme() === 'light' ? 'Dark theme' : 'Light theme' }}
        </button>
        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="signOut()" [disabled]="signingOut()">
          <eb-icon name="log-out" /> Sign out
        </button>
      </div>
    </ng-template>
  `,
  styles: `
    .avatar-btn {
      display: grid;
      place-items: center;
      width: 40px;
      height: 40px;
      padding: 0;
      border: 0;
      border-radius: 50%;
      background: none;
      &:hover .avatar,
      &[aria-expanded='true'] .avatar {
        box-shadow: 0 0 0 3px var(--eb-accent-subtle-2);
      }
      &:focus-visible {
        border-radius: 50%;
      }
    }
    .avatar {
      display: grid;
      place-items: center;
      width: 32px;
      height: 32px;
      border-radius: 50%;
      background: var(--eb-brand-gradient);
      color: #fff;
      font-size: var(--eb-fs-xs);
      font-weight: var(--eb-fw-bold);
      letter-spacing: 0.02em;
      transition: box-shadow var(--eb-duration) var(--eb-ease);
    }
    .account {
      width: 264px;
    }
    .head {
      padding: var(--eb-space-2);
    }
    .name {
      font-weight: var(--eb-fw-semibold);
    }
    .roles {
      display: flex;
      flex-wrap: wrap;
      gap: 4px;
      margin-top: var(--eb-space-2);
    }
  `,
})
export class UserMenuComponent {
  protected readonly auth = inject(AuthService);
  protected readonly theme = inject(ThemeService);
  protected readonly labels = ROLE_LABELS;
  readonly variant = input<'rail' | 'bar'>('bar');
  protected readonly signingOut = signal(false);
  protected readonly positions = computed<ConnectedPosition[]>(() =>
    this.variant() === 'rail'
      ? [
          { originX: 'end', originY: 'bottom', overlayX: 'start', overlayY: 'bottom', offsetX: 10 },
          { originX: 'end', originY: 'top', overlayX: 'start', overlayY: 'top', offsetX: 10 },
        ]
      : [{ originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 6 }],
  );
  protected readonly name = computed(() => {
    const user = this.auth.user();
    return user?.displayName || user?.username || '';
  });
  protected readonly initials = computed(() =>
    this.name()
      .split(/[\s._-]+/)
      .filter(Boolean)
      .slice(0, 2)
      .map((part) => part[0]!.toUpperCase())
      .join(''),
  );

  async signOut(): Promise<void> {
    this.signingOut.set(true);
    try {
      await this.auth.logout();
    } finally {
      this.signingOut.set(false);
    }
  }
}
