import { Overlay } from '@angular/cdk/overlay';
import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ShellNav } from './shell-nav.service';
import { FeedUnread, unreadBadge } from '@core/feed/feed-unread.service';

export const TAB_COUNT = 4;

/** Mobile navigation (below 900px): four primary destinations and "More" (a bottom sheet with the rest). */
@Component({
  selector: 'eb-tab-bar',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<nav class="tabbar" aria-label="Main">
    <ul role="list">
      @for (item of tabs(); track item.id) {
        <li>
          <a class="tab" [routerLink]="item.link" [class.is-active]="nav.activeId() === item.id" [attr.aria-current]="nav.activeId() === item.id ? 'page' : null" [attr.data-tab]="item.id">
            <span class="pill">
              <eb-icon [name]="item.icon" [size]="22" />
              @if (item.id === 'feed' && unread() > 0) {
                <span class="count" data-test="tab-badge-feed" aria-hidden="true">{{ badge(unread()) }}</span>
              }
            </span>
            <span class="label">
              {{ item.label }}
              @if (item.id === 'feed' && unread() > 0) {
                <span class="eb-visually-hidden">, {{ unread() }} unread</span>
              }
            </span>
          </a>
        </li>
      }
      <li>
        <button type="button" class="tab" [class.is-active]="moreActive()" (click)="openMore()" aria-haspopup="dialog" data-tab="more">
          <span class="pill"><eb-icon name="menu" [size]="22" /></span>
          <span class="label">More</span>
        </button>
      </li>
    </ul>
  </nav>`,
  styles: `
    .tabbar {
      height: calc(var(--eb-tabbar-h) + env(safe-area-inset-bottom, 0px));
      padding-bottom: env(safe-area-inset-bottom, 0px);
      background: var(--eb-nav-bg);
      border-top: 1px solid var(--eb-border-subtle);
      box-shadow: 0 -6px 20px -12px rgba(30, 27, 58, 0.18);
    }
    ul {
      display: grid;
      grid-template-columns: repeat(5, 1fr);
      height: var(--eb-tabbar-h);
    }
    .tab {
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: 2px;
      width: 100%;
      height: 100%;
      border: 0;
      background: none;
      color: var(--eb-text-2);
      text-decoration: none;
      &:hover {
        text-decoration: none;
      }
    }
    .pill {
      position: relative;
      display: grid;
      place-items: center;
      width: 52px;
      height: 28px;
      border-radius: var(--eb-radius-pill);
    }
    .label {
      font-size: var(--eb-fs-xs);
      font-weight: var(--eb-fw-medium);
    }
    .is-active {
      color: var(--eb-accent-text);
      .pill {
        background: var(--eb-accent-subtle-2);
      }
      .label {
        font-weight: var(--eb-fw-semibold);
      }
    }
    .count {
      position: absolute;
      top: -4px;
      right: 6px;
      min-width: 17px;
      height: 17px;
      padding: 0 4px;
      border: 2px solid var(--eb-surface);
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
export class TabBarComponent {
  protected readonly nav = inject(ShellNav);
  protected readonly unread = inject(FeedUnread).count;
  protected readonly badge = unreadBadge;
  private readonly dialogs = inject(DialogService);
  private readonly overlay = inject(Overlay);

  /** Primary items first, topped up with the next top-zone items. */
  protected readonly tabs = computed(() => {
    const top = this.nav.top().filter((i) => !i.soon);
    const primary = top.filter((i) => i.primary);
    return [...primary, ...top.filter((i) => !i.primary)].slice(0, TAB_COUNT);
  });
  protected readonly moreActive = computed(() => {
    const id = this.nav.activeId();
    return id !== null && !this.tabs().some((t) => t.id === id);
  });

  async openMore(): Promise<void> {
    const { MoreSheetComponent } = await import('./more-sheet.component');
    const tabIds = this.tabs().map((t) => t.id);
    this.dialogs.open(MoreSheetComponent, { exclude: tabIds }, {
      width: '100%',
      maxWidth: '560px',
      panelClass: ['eb-dialog-panel', 'eb-sheet-panel'],
      ariaLabelledBy: 'more-title',
      positionStrategy: this.overlay.position().global().bottom('0').centerHorizontally(),
    });
  }
}
