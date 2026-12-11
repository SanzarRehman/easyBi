import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ConnectedPosition } from '@angular/cdk/overlay';
import { ChangeDetectionStrategy, Component, ElementRef, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthService } from '@core/auth/auth.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { LogoComponent } from '@shared/components/logo/logo.component';
import { CREATE_LABELS, CREATE_ICONS } from './create-labels';
import { CreateService } from './create.service';
import { HelpService } from './help/help.service';
import { ShellNav } from './shell-nav.service';
import { FeedUnread, unreadBadge } from '@core/feed/feed-unread.service';
import { UserMenuComponent } from './user-menu.component';

const RIGHT: ConnectedPosition[] = [
  { originX: 'end', originY: 'top', overlayX: 'start', overlayY: 'top', offsetX: 10 },
  { originX: 'end', originY: 'bottom', overlayX: 'start', overlayY: 'bottom', offsetX: 10 },
];

/**
 * The navigation rail (desktop): logo, large icon + label destinations, Create menu, then Admin, Help and the
 * account menu at the bottom. Arrow keys move between items; each item has a tooltip with what it holds.
 */
@Component({
  selector: 'eb-rail',
  imports: [RouterLink, CdkMenuTrigger, CdkMenu, CdkMenuItem, IconComponent, LogoComponent, UserMenuComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<nav class="rail" aria-label="Main" (keydown)="onKey($event)">
    <a class="brand" routerLink="/" aria-label="EasyBI home">
      <eb-logo [size]="34" [decorative]="true" />
    </a>
    <ul role="list" class="items">
      @for (item of top(); track item.id) {
        <li class="slot">
          <a
            class="rail-item"
            [routerLink]="item.link"
            [class.is-active]="active() === item.id"
            [attr.aria-current]="active() === item.id ? 'page' : null"
            [attr.aria-describedby]="'rail-tip-' + item.id"
            [attr.data-rail]="item.id"
            [class.is-soon]="item.soon"
          >
            <span class="pill">
              <eb-icon [name]="item.icon" [size]="24" [stroke]="active() === item.id ? 2 : 1.75" />
              @if (item.id === 'feed' && unread() > 0) {
                <span class="count" data-test="rail-badge-feed" aria-hidden="true">{{ badge(unread()) }}</span>
              }
            </span>
            <span class="label">
              {{ item.label }}
              @if (item.id === 'feed' && unread() > 0) {
                <span class="eb-visually-hidden">, {{ unread() }} unread</span>
              }
            </span>
          </a>
          <span class="tip" role="tooltip" [id]="'rail-tip-' + item.id">{{ item.soon ? 'Coming soon: ' + item.hint : item.hint }}</span>
        </li>
      }
      <li class="slot">
        <button type="button" class="rail-item create" [cdkMenuTriggerFor]="createMenu" [cdkMenuPosition]="right" aria-describedby="rail-tip-create" data-rail="create">
          <span class="pill"><eb-icon name="plus" [size]="22" [stroke]="2.1" /></span>
          <span class="label">Create</span>
        </button>
        <span class="tip" role="tooltip" id="rail-tip-create">New report, dashboard, dataset, space or data source</span>
      </li>
    </ul>
    <ul role="list" class="items bottom">
      @for (item of bottom(); track item.id) {
        <li class="slot">
          <a
            class="rail-item"
            [routerLink]="item.link"
            [class.is-active]="active() === item.id"
            [attr.aria-current]="active() === item.id ? 'page' : null"
            [attr.aria-describedby]="'rail-tip-' + item.id"
            [attr.data-rail]="item.id"
          >
            <span class="pill"><eb-icon [name]="item.icon" [size]="22" [stroke]="active() === item.id ? 2 : 1.75" /></span>
            <span class="label">{{ item.label }}</span>
          </a>
          <span class="tip" role="tooltip" [id]="'rail-tip-' + item.id">{{ item.hint }}</span>
        </li>
      }
      <li class="slot">
        <button type="button" class="rail-item" [cdkMenuTriggerFor]="helpMenu" [cdkMenuPosition]="right" data-rail="help">
          <span class="pill"><eb-icon name="help" [size]="22" [stroke]="1.75" /></span>
          <span class="label">Help</span>
        </button>
      </li>
      <li class="slot account"><eb-user-menu variant="rail" /></li>
    </ul>
  </nav>

  <ng-template #createMenu>
    <div class="eb-menu" cdkMenu aria-label="Create">
      @for (kind of createKinds(); track kind) {
        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="create.create(kind)">
          <eb-icon [name]="createIcons[kind]" /> {{ createLabels[kind] }}
        </button>
      }
    </div>
  </ng-template>
  <ng-template #helpMenu>
    <div class="eb-menu" cdkMenu aria-label="Help">
      <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="help.whatsNew()"><eb-icon name="gift" /> What's new</button>
      <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="help.shortcuts()"><eb-icon name="keyboard" /> Keyboard shortcuts</button>
    </div>
  </ng-template>`,
  styles: `
    :host {
      display: block;
      height: 100%;
    }
    .rail {
      display: flex;
      flex-direction: column;
      align-items: stretch;
      width: var(--eb-rail-w);
      height: 100%;
      padding: var(--eb-space-3) 0 var(--eb-space-3);
      background: var(--eb-nav-bg);
      border-right: 1px solid var(--eb-border-subtle);
    }
    .brand {
      display: grid;
      place-items: center;
      height: 44px;
      margin: 0 auto var(--eb-space-3);
      width: 52px;
      border-radius: var(--eb-radius-lg);
      &:hover {
        text-decoration: none;
      }
    }
    .items {
      display: flex;
      flex-direction: column;
      gap: 2px;
    }
    .bottom {
      margin-top: auto;
      padding-top: var(--eb-space-2);
    }
    .slot {
      position: relative;
      display: flex;
      justify-content: center;
    }
    .rail-item {
      position: relative;
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: 3px;
      width: 68px;
      padding: 5px 0 6px;
      border: 0;
      border-radius: var(--eb-radius-lg);
      background: none;
      color: var(--eb-text-2);
      text-decoration: none;
      &:hover {
        color: var(--eb-text);
        text-decoration: none;
        .pill {
          background: var(--eb-surface-3);
        }
      }
      &:focus-visible {
        border-radius: var(--eb-radius-lg);
      }
    }
    .pill {
      position: relative;
      display: grid;
      place-items: center;
      width: 46px;
      height: 32px;
      border-radius: var(--eb-radius-pill);
      transition: background var(--eb-duration) var(--eb-ease), color var(--eb-duration) var(--eb-ease);
    }
    .label {
      font-size: var(--eb-fs-xs);
      font-weight: var(--eb-fw-medium);
      line-height: 1.15;
      letter-spacing: 0.005em;
    }
    .rail-item.is-active {
      color: var(--eb-accent-text);
      .pill {
        background: var(--eb-accent-subtle-2);
      }
      .label {
        font-weight: var(--eb-fw-semibold);
      }
      &::before {
        content: '';
        position: absolute;
        left: -4px;
        top: 9px;
        width: 3px;
        height: 24px;
        border-radius: 0 3px 3px 0;
        background: var(--eb-accent);
      }
    }
    .create .pill {
      border: 1.5px dashed var(--eb-border-strong);
    }
    .create:hover .pill,
    .create[aria-expanded='true'] .pill {
      border-color: var(--eb-accent);
      color: var(--eb-accent-text);
      background: var(--eb-accent-subtle);
    }
    .rail-item.is-soon:not(.is-active) {
      color: var(--eb-text-3);
    }
    .account {
      padding-top: var(--eb-space-2);
    }
    .tip {
      position: absolute;
      left: calc(100% + 2px);
      top: 50%;
      z-index: var(--eb-z-dropdown);
      transform: translate(-4px, -50%);
      width: max-content;
      max-width: 240px;
      padding: 6px 10px;
      border-radius: var(--eb-radius);
      background: var(--eb-surface-inverse);
      color: var(--eb-text-inverse);
      font-size: var(--eb-fs-sm);
      line-height: 1.35;
      box-shadow: var(--eb-shadow-md);
      opacity: 0;
      visibility: hidden;
      pointer-events: none;
      transition: opacity var(--eb-duration) var(--eb-ease), transform var(--eb-duration) var(--eb-ease), visibility 0s linear var(--eb-duration);
    }
    .rail-item:hover + .tip,
    .rail-item:focus-visible + .tip {
      opacity: 1;
      visibility: visible;
      transform: translate(0, -50%);
      transition-delay: 350ms, 350ms, 0s;
    }
    .rail-item[aria-expanded='true'] + .tip {
      display: none;
    }
    @media (max-height: 700px) {
      .brand {
        margin-bottom: var(--eb-space-1);
      }
      .rail-item {
        padding: 3px 0 4px;
      }
      .pill {
        height: 28px;
      }
    }
    .count {
      position: absolute;
      top: -3px;
      right: 2px;
      min-width: 17px;
      height: 17px;
      padding: 0 4px;
      border: 2px solid var(--eb-nav-bg);
      border-radius: 999px;
      background: var(--eb-danger);
      color: var(--eb-on-danger);
      font-size: 10px;
      font-weight: var(--eb-fw-bold);
      line-height: 13px;
      text-align: center;
      box-sizing: border-box;
    }
  `,
})
export class RailComponent {
  private readonly auth = inject(AuthService);
  private readonly nav = inject(ShellNav);
  protected readonly unread = inject(FeedUnread).count;
  protected readonly badge = unreadBadge;
  private readonly host = inject(ElementRef<HTMLElement>);
  protected readonly create = inject(CreateService);
  protected readonly help = inject(HelpService);
  protected readonly right = RIGHT;
  protected readonly createLabels = CREATE_LABELS;
  protected readonly createIcons = CREATE_ICONS;

  protected readonly top = this.nav.top;
  protected readonly bottom = this.nav.bottom;
  protected readonly active = this.nav.activeId;
  protected readonly createKinds = computed(() => {
    this.auth.roles();
    return this.create.kinds();
  });

  /** Up / Down (and Home / End) move focus between rail items. */
  onKey(event: KeyboardEvent): void {
    if (!['ArrowDown', 'ArrowUp', 'Home', 'End'].includes(event.key)) return;
    const items = Array.from((this.host.nativeElement as HTMLElement).querySelectorAll<HTMLElement>('.rail-item, .avatar-btn'));
    const index = items.indexOf(document.activeElement as HTMLElement);
    if (index < 0) return;
    event.preventDefault();
    const next =
      event.key === 'Home' ? 0 : event.key === 'End' ? items.length - 1 : (index + (event.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length;
    items[next].focus();
  }
}
