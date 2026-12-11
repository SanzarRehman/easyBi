import { ChangeDetectionStrategy, Component, computed, effect, inject, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ConversationList } from '@core/ai/conversation-list.service';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { ReportApi } from '@core/api/report-api.service';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { LayoutService } from '@core/layout/layout.service';
import { NavLink, activeChildLink, pathOf } from '@core/nav/nav-items';
import { IconComponent } from '@shared/components/icon/icon.component';
import { IconName } from '@shared/components/icon/icons';
import { forkJoin, map, of } from 'rxjs';
import { RecentEntry, mergeRecent, recentLink } from '@shared/recent/recent';
import { SpaceBadgeComponent } from '@shared/spaces/space-badge.component';
import { ShellNav } from './shell-nav.service';
import { unreadBadge } from '@core/feed/feed-unread.service';
import { PendingRelationships } from '@core/graph/pending-relationships.service';

/**
 * Section panel next to the rail: the destinations of the current section (Library, Data, Admin) or the list of
 * spaces, plus recent items in Library and the saved conversations in Ask. Closable; the choice is remembered (LayoutService).
 */
@Component({
  selector: 'eb-section-panel',
  imports: [RouterLink, IconComponent, SpaceBadgeComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (item(); as item) {
    <nav class="panel" [attr.aria-label]="item.label" data-test="section-panel">
      <header class="head">
        <h2>{{ item.label }}</h2>
        <button type="button" class="eb-btn eb-btn--ghost eb-btn--icon eb-btn--sm" (click)="layout.sectionPanelOpen.set(false)" [attr.aria-label]="'Hide the ' + item.label + ' panel'">
          <eb-icon name="panel-left" [size]="15" />
        </button>
      </header>
      @if (item.id === 'ask') {
        <ul role="list" class="links">
          <li>
            <a class="link" routerLink="/ask" [class.is-active]="path() === '/ask'" [attr.aria-current]="path() === '/ask' ? 'page' : null" data-test="panel-new-conversation">
              <eb-icon name="plus-circle" /> New conversation
            </a>
          </li>
        </ul>
        <h3 class="group">Recent</h3>
        <ul role="list" class="links" data-test="conversation-list">
          @for (c of conversations.items(); track c.id) {
            <li>
              <a
                class="link recent convo"
                [routerLink]="['/ask', c.id]"
                [class.is-active]="path() === '/ask/' + c.id"
                [attr.aria-current]="path() === '/ask/' + c.id ? 'page' : null"
                [title]="c.title + ' · ' + c.workspaceName"
              >
                <eb-icon name="messages" />
                <span class="eb-truncate">{{ c.title }}</span>
              </a>
            </li>
          } @empty {
            @if (conversations.failed()) {
              <li class="none">Could not load conversations</li>
            } @else if (!conversations.loading()) {
              <li class="none">No conversations yet</li>
            }
          }
        </ul>
      } @else if (item.id === 'spaces') {
        <ul role="list" class="links">
          <li>
            <a class="link" routerLink="/workspaces" [class.is-active]="path() === '/workspaces'" [attr.aria-current]="path() === '/workspaces' ? 'page' : null">
              <eb-icon name="spaces" /> All spaces
            </a>
          </li>
        </ul>
        <h3 class="group">Your spaces</h3>
        <ul role="list" class="links">
          @for (ws of spaces.value() ?? []; track ws.id) {
            <li>
              <a class="link" [routerLink]="['/workspaces', ws.id]" [class.is-active]="path() === '/workspaces/' + ws.id" [attr.aria-current]="path() === '/workspaces/' + ws.id ? 'page' : null">
                <eb-space-badge [space]="ws" [size]="22" />
                <span class="eb-truncate">{{ ws.name }}</span>
              </a>
            </li>
          } @empty {
            @if (!spaces.isLoading()) {
              <li class="none">No spaces yet</li>
            }
          }
        </ul>
      } @else {
        <ul role="list" class="links">
          @for (link of item.children; track link.link) {
            <li>
              <a class="link" [routerLink]="link.link" [class.is-active]="active(link)" [attr.aria-current]="active(link) ? 'page' : null">
                <eb-icon [name]="link.icon" /> {{ link.label }}
                @if (link.badge === 'pendingRelationships' && pendingRelationships.count() > 0) {
                  <span class="count" data-test="panel-badge-relationships" aria-hidden="true">{{ badge(pendingRelationships.count()) }}</span>
                  <span class="eb-visually-hidden">, {{ pendingRelationships.count() }} pending review</span>
                }
              </a>
            </li>
          }
        </ul>
        @if (item.id === 'library') {
          <h3 class="group">Recent</h3>
          <ul role="list" class="links">
            @for (r of recent.value() ?? []; track r.kind + r.id) {
              <li>
                <a class="link recent" [routerLink]="link(r)">
                  <eb-icon [name]="kindIcon[r.kind]" />
                  <span class="eb-truncate">{{ r.name }}</span>
                </a>
              </li>
            } @empty {
              @if (!recent.isLoading()) {
                <li class="none">Nothing opened yet</li>
              }
            }
          </ul>
        }
      }
    </nav>
  }`,
  styles: `
    :host {
      display: block;
      height: 100%;
    }
    .panel {
      width: var(--eb-flyout-w);
      height: 100%;
      overflow-y: auto;
      padding: var(--eb-space-3) var(--eb-space-3) var(--eb-space-6);
      background: var(--eb-flyout-bg);
      border-right: 1px solid var(--eb-border-subtle);
    }
    .head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      height: 32px;
      padding: 0 var(--eb-space-1) 0 var(--eb-space-2);
      margin-bottom: var(--eb-space-2);
      h2 {
        font-size: var(--eb-fs-lg);
        font-weight: var(--eb-fw-display);
        letter-spacing: -0.015em;
      }
    }
    .group {
      margin: var(--eb-space-5) var(--eb-space-2) var(--eb-space-1);
      font-size: var(--eb-fs-sm);
      font-weight: var(--eb-fw-semibold);
      color: var(--eb-text-3);
    }
    .links {
      display: flex;
      flex-direction: column;
      gap: 1px;
    }
    .link {
      display: flex;
      align-items: center;
      gap: 10px;
      height: 34px;
      padding: 0 var(--eb-space-2);
      border-radius: var(--eb-radius);
      color: var(--eb-text-2);
      font-weight: var(--eb-fw-medium);
      text-decoration: none;
      min-width: 0;
      eb-icon {
        color: var(--eb-text-3);
      }
      &:hover {
        background: var(--eb-surface-3);
        color: var(--eb-text);
        text-decoration: none;
      }
      &.is-active {
        background: var(--eb-accent-subtle);
        color: var(--eb-accent-text);
        eb-icon {
          color: inherit;
        }
      }
    }
    .recent {
      font-weight: var(--eb-fw-regular);
    }
    .count {
      margin-left: auto;
      min-width: 20px;
      padding: 0 6px;
      border-radius: var(--eb-radius-pill);
      background: var(--eb-warning-bg);
      color: var(--eb-text);
      font-size: var(--eb-fs-2xs);
      font-weight: var(--eb-fw-bold);
      line-height: 18px;
      text-align: center;
    }
    .none {
      padding: var(--eb-space-1) var(--eb-space-2);
      color: var(--eb-text-3);
    }
  `,
})
export class SectionPanelComponent {
  private readonly nav = inject(ShellNav);
  private readonly dashboards = inject(DashboardApi);
  private readonly reports = inject(ReportApi);
  private readonly workspaces = inject(WorkspaceApi);
  protected readonly layout = inject(LayoutService);
  protected readonly conversations = inject(ConversationList);
  protected readonly kindIcon: Record<RecentEntry['kind'], IconName> = { dashboard: 'dashboard', report: 'chart' };

  protected readonly item = computed(() => (this.nav.panelVisible() ? this.nav.activeItem() : null));
  protected readonly path = computed(() => pathOf(this.nav.url()));
  private readonly section = computed(() => this.item()?.id ?? null);

  protected readonly recent = rxResource({
    request: () => this.section() === 'library',
    loader: ({ request }) =>
      request
        ? forkJoin([this.dashboards.list(), this.reports.list()]).pipe(map(([d, r]) => mergeRecent(d, r)))
        : of([] as RecentEntry[]),
  });
  protected readonly spaces = rxResource({
    request: () => this.section() === 'spaces',
    loader: ({ request }) => (request ? this.workspaces.list() : of([])),
  });

  protected readonly link = recentLink;
  protected readonly pendingRelationships = inject(PendingRelationships);
  protected readonly badge = unreadBadge;

  constructor() {
    effect(() => {
      if (this.section() === 'ask') untracked(() => this.conversations.reload());
    });
    // The pending-review badge of "Relationships" loads the first time the Data section shows it.
    effect(() => {
      if (this.item()?.children.some((c) => c.badge)) untracked(() => this.pendingRelationships.ensureLoaded());
    });
    // Moving between space pages (after creating, renaming or archiving one): refresh "Your spaces", keeping the old
    // list on screen meanwhile.
    let lastPath: string | null = null;
    effect(() => {
      const path = this.path();
      const previous = lastPath;
      lastPath = path;
      if (previous !== null && previous !== path && previous.startsWith('/workspaces') && path.startsWith('/workspaces')) {
        untracked(() => this.spaces.reload());
      }
    });
  }

  private readonly activeLink = computed(() => activeChildLink(this.nav.url(), this.item()?.children ?? []));

  protected active(link: NavLink): boolean {
    return this.activeLink() === link.link;
  }
}
