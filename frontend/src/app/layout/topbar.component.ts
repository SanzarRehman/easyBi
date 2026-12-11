import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { AuthService } from '@core/auth/auth.service';
import { AiStatusService } from '@core/ai/ai-status.service';
import { CATALOG_READERS } from '@core/auth/roles';
import { FEATURES } from '@core/features';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { LayoutService } from '@core/layout/layout.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { LogoComponent } from '@shared/components/logo/logo.component';
import { GlobalSearchComponent } from './global-search.component';
import { ShellNav } from './shell-nav.service';
import { FeedUnread, unreadBadge } from '@core/feed/feed-unread.service';
import { UserMenuComponent } from './user-menu.component';

/**
 * Slim top bar: section panel toggle, breadcrumbs, catalog search (⌘K or "/"), Ask AI, notifications; on mobile
 * also the logo and the account menu (the rail is replaced by the tab bar there).
 */
@Component({
  selector: 'eb-topbar',
  imports: [RouterLink, RouterLinkActive, IconComponent, LogoComponent, GlobalSearchComponent, UserMenuComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<header class="topbar">
    <a class="mobile-only brand" routerLink="/" aria-label="EasyBI home"><eb-logo [size]="28" [decorative]="true" /></a>
    @if (nav.panelAvailable() && !layout.sectionPanelOpen()) {
      <button
        type="button"
        class="eb-btn eb-btn--ghost eb-btn--icon desktop-only"
        (click)="layout.sectionPanelOpen.set(true)"
        [attr.aria-label]="'Show the ' + nav.activeItem()?.label + ' panel'"
        data-test="show-section-panel"
      >
        <eb-icon name="panel-left" />
      </button>
    }
    <nav class="crumbs" aria-label="Breadcrumb">
      <ol role="list">
        @for (crumb of breadcrumbs.crumbs(); track $index; let last = $last) {
          <li>
            @if (crumb.url && !last) {
              <a [routerLink]="crumb.url">{{ crumb.label }}</a>
              <eb-icon name="chevron-right" [size]="12" class="sep" />
            } @else {
              <span aria-current="page" class="current">{{ crumb.label }}</span>
            }
          </li>
        }
      </ol>
    </nav>
    <div class="search-slot">
      @if (canSearch()) {
        <eb-global-search />
      }
    </div>
    <div class="actions">
      @if (ai.canAsk()) {
        <a class="ask" routerLink="/ask" routerLinkActive="is-active" ariaCurrentWhenActive="page" data-test="topbar-ask">
          <eb-icon name="sparkles" [size]="15" /> <span class="ask-label">Ask AI</span>
        </a>
      }
      @if (feedShown) {
        <a class="eb-btn eb-btn--ghost eb-btn--icon bell" routerLink="/feed" [attr.aria-label]="unread() ? 'Feed, ' + unread() + ' unread' : 'Feed'" data-test="topbar-bell">
          <eb-icon name="bell" [size]="18" />
          @if (unread() > 0) {
            <span class="count" data-test="topbar-badge" aria-hidden="true">{{ badge(unread()) }}</span>
          }
        </a>
      }
      <eb-user-menu class="mobile-only" variant="bar" />
    </div>
  </header>`,
  styles: `
    .topbar {
      display: flex;
      align-items: center;
      gap: var(--eb-space-3);
      height: var(--eb-topbar-h);
      padding: 0 var(--eb-space-4) 0 var(--eb-space-5);
      background: color-mix(in srgb, var(--eb-surface) 88%, transparent);
      backdrop-filter: saturate(1.4) blur(8px);
      border-bottom: 1px solid var(--eb-border-subtle);
    }
    .mobile-only {
      display: none;
    }
    @media (max-width: 900px) {
      .topbar {
        padding: 0 var(--eb-space-2) 0 var(--eb-space-3);
        gap: var(--eb-space-2);
      }
      .mobile-only {
        display: inline-flex;
      }
      .desktop-only {
        display: none;
      }
      .crumbs {
        flex: 0 1 auto;
        max-width: 38%;
      }
      .crumbs li:not(:last-child) {
        display: none;
      }
      .search-slot {
        min-width: 0;
      }
    }
    .brand:hover {
      text-decoration: none;
    }
    .crumbs {
      flex: 0 1 auto;
      min-width: 0;
      ol {
        display: flex;
        align-items: center;
        gap: 6px;
        overflow: hidden;
      }
      li {
        display: flex;
        align-items: center;
        gap: 6px;
        min-width: 0;
        white-space: nowrap;
      }
      a {
        color: var(--eb-text-2);
      }
      .sep {
        color: var(--eb-text-3);
      }
      .current {
        color: var(--eb-text);
        font-size: var(--eb-fs-md);
        font-weight: var(--eb-fw-semibold);
        overflow: hidden;
        text-overflow: ellipsis;
      }
    }
    .search-slot {
      flex: 1 1 auto;
      display: flex;
      justify-content: center;
      min-width: 120px;
    }
    .actions {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
    }
    .ask {
      position: relative;
      display: inline-flex;
      align-items: center;
      gap: 6px;
      height: 32px;
      padding: 0 14px 0 11px;
      border-radius: var(--eb-radius-pill);
      color: var(--eb-ai);
      font-weight: var(--eb-fw-semibold);
      background:
        linear-gradient(var(--eb-surface), var(--eb-surface)) padding-box,
        var(--eb-ai-gradient) border-box;
      border: 1.5px solid transparent;
      white-space: nowrap;
      &:hover,
      &.is-active {
        text-decoration: none;
        background:
          linear-gradient(var(--eb-ai-bg), var(--eb-ai-bg)) padding-box,
          var(--eb-ai-gradient) border-box;
      }
      &:focus-visible {
        border-radius: var(--eb-radius-pill);
      }
    }
    @media (max-width: 600px) {
      .ask-label {
        display: none;
      }
      .ask {
        padding: 0 8px;
      }
    }
    .bell {
      position: relative;
      color: var(--eb-text-2);
    }
    .count {
      position: absolute;
      top: 1px;
      right: 0;
      min-width: 16px;
      height: 16px;
      padding: 0 4px;
      border: 2px solid var(--eb-surface);
      border-radius: 999px;
      background: var(--eb-danger);
      color: var(--eb-on-danger);
      font-size: 9px;
      font-weight: var(--eb-fw-bold);
      line-height: 12px;
      text-align: center;
      box-sizing: border-box;
    }
  `,
})
export class TopbarComponent {
  private readonly auth = inject(AuthService);
  protected readonly breadcrumbs = inject(BreadcrumbService);
  protected readonly layout = inject(LayoutService);
  protected readonly ai = inject(AiStatusService);
  protected readonly nav = inject(ShellNav);
  protected readonly unread = inject(FeedUnread).count;
  protected readonly badge = unreadBadge;
  protected readonly feedShown = FEATURES.feed !== 'off';
  protected readonly canSearch = computed(() => this.auth.hasAnyRole(CATALOG_READERS));
}
