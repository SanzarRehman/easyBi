import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { HomeApi } from '@core/api/home-api.service';
import { HomeView, LibraryItem, SuggestedQuestion, WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { AI_DESCRIPTION_ADMINS, CATALOG_READERS, SCAN_OPERATORS } from '@core/auth/roles';
import { AiStatusService } from '@core/ai/ai-status.service';
import { FeedUnread } from '@core/feed/feed-unread.service';
import { FEATURES } from '@core/features';
import { SEVERITY_LABELS, SEVERITY_TONES, TYPE_ICONS as FEED_ICONS } from '@features/feed/feed-items';
import { FavoriteService } from '@features/library/favorite.service';
import { LibraryCardComponent } from '@features/library/library-card.component';
import { SetupCalloutComponent } from '@features/setup/setup-callout.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { StatTileComponent } from '@shared/components/stat-tile/stat-tile.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, DateTimePipe, DurationPipe } from '@shared/pipes/format.pipes';
import { formatCount } from '@shared/pipes/format';
import { SpaceBadgeComponent } from '@shared/spaces/space-badge.component';
import { spaceCover } from '@shared/spaces/space-style';
import { WorkspaceContext } from '@shared/workspace/workspace-context.service';
import { of } from 'rxjs';

/** Home shows at most this many suggested questions (the server may send up to six). */
export const MAX_SUGGESTIONS = 4;

/** The time-of-day greeting (the browser's clock, not the server's). */
export function greetingFor(hour: number): string {
  return hour < 5 ? 'Good evening' : hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening';
}

/** The space the composer starts in: the one in use elsewhere in the app when the user is a member, else the first. */
export function defaultSpace(spaces: readonly WorkspaceView[], current: number | null): number | null {
  return spaces.find((w) => w.id === current)?.id ?? spaces[0]?.id ?? null;
}

/**
 * Home, chat first (GET /api/home): greeting and the Ask composer with its own space choice (it does not change
 * the space used elsewhere), up to four suggested questions, then the feed preview, favorites, recent items and
 * conversations, the user's spaces and, for catalog readers, the catalog at a glance. With AI off the composer
 * explains how an administrator turns it on; the rest works as usual.
 */
@Component({
  selector: 'eb-home',
  imports: [
    RouterLink,
    IconComponent,
    StatTileComponent,
    StatusPillComponent,
    SkeletonComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    LibraryCardComponent,
    SetupCalloutComponent,
    SpaceBadgeComponent,
    AgoPipe,
    DateTimePipe,
    DurationPipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './home.component.html',
  styleUrl: './home.component.scss',
})
export class HomeComponent {
  protected readonly auth = inject(AuthService);
  private readonly catalogApi = inject(CatalogApi);
  private readonly homeApi = inject(HomeApi);
  private readonly workspaceApi = inject(WorkspaceApi);
  private readonly favorites = inject(FavoriteService);
  private readonly unread = inject(FeedUnread);
  private readonly router = inject(Router);
  private readonly context = inject(WorkspaceContext);
  protected readonly ai = inject(AiStatusService);

  protected readonly feedOn = FEATURES.feed === 'on';
  protected readonly canReadCatalog = computed(() => this.auth.hasAnyRole(CATALOG_READERS));
  protected readonly canScan = computed(() => this.auth.hasAnyRole(SCAN_OPERATORS));
  protected readonly isAiAdmin = computed(() => this.auth.hasAnyRole(AI_DESCRIPTION_ADMINS));

  protected readonly home = rxResource({ loader: () => this.homeApi.get() });
  /** All the user's spaces, for the composer (Home's own list holds six at most). */
  protected readonly allSpaces = rxResource({ loader: () => this.workspaceApi.list() });
  protected readonly overview = rxResource({
    request: () => this.canReadCatalog(),
    loader: ({ request }) => (request ? this.catalogApi.overview() : of(null)),
  });

  /** Favorites as shown: unstarring one on Home removes it from the row. */
  protected readonly favoriteItems = signal<LibraryItem[]>([]);
  protected readonly question = signal('');
  /** The composer's space; null until the spaces are loaded. */
  protected readonly space = signal<number | null>(null);

  protected readonly view = computed<HomeView | undefined>(() => this.home.value());
  protected readonly aiOn = computed(() => this.ai.canAsk() && this.view()?.aiEnabled !== false);
  protected readonly suggestions = computed(() => (this.view()?.suggestedQuestions ?? []).slice(0, MAX_SUGGESTIONS));
  protected readonly spaceList = computed(() => this.allSpaces.value() ?? []);
  protected readonly firstName = computed(() => {
    const user = this.auth.user();
    const name = this.view()?.displayName || user?.displayName || user?.username || '';
    return name.split(/[\s.]/)[0];
  });
  protected readonly greeting = computed(() => greetingFor(new Date().getHours()));
  protected readonly count = formatCount;
  protected readonly cover = spaceCover;
  protected readonly feedIcons = FEED_ICONS;
  protected readonly tones = SEVERITY_TONES;
  protected readonly severityLabels = SEVERITY_LABELS;

  constructor() {
    effect(() => {
      const view = this.view();
      untracked(() => {
        if (!view) return;
        this.favoriteItems.set(view.favorites);
        this.unread.set(view.unreadFeedCount);
      });
    });
    effect(() => {
      const spaces = this.spaceList();
      untracked(() => {
        if (this.space() === null || !spaces.some((w) => w.id === this.space())) this.space.set(defaultSpace(spaces, this.context.current()));
      });
    });
  }

  /** Sends the question to a new conversation on the Ask page, in the composer's space. */
  ask(text: string = this.question()): void {
    const q = text.trim();
    const space = this.space();
    if (!q || space === null) return;
    void this.router.navigate(['/ask'], { queryParams: { q, send: 1, workspaceId: space } });
  }

  /** "Build a dashboard": plans a whole dashboard from the composer's text, in the composer's space. */
  buildDashboard(): void {
    const space = this.space();
    if (space === null) return;
    const request = this.question().trim();
    void this.router.navigate(['/dashboards/ai'], { queryParams: request ? { workspaceId: space, request } : { workspaceId: space } });
  }

  /** A suggestion carries its own space and dataset. */
  askSuggestion(s: SuggestedQuestion): void {
    const queryParams: Record<string, string | number> = { q: s.question, send: 1, workspaceId: s.workspaceId };
    if (s.datasetId !== null) queryParams['datasetId'] = s.datasetId;
    void this.router.navigate(['/ask'], { queryParams });
  }

  onKey(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      this.ask();
    }
  }

  chooseSpace(value: string): void {
    const id = Number(value);
    this.space.set(Number.isFinite(id) && id > 0 ? id : null);
  }

  toggleFavorite(item: LibraryItem, favorite: boolean): void {
    const before = this.favoriteItems();
    this.favoriteItems.set(favorite ? before : before.filter((i) => !(i.type === item.type && i.id === item.id)));
    this.favorites.set(item.type, item.id, item.name, favorite).subscribe((ok) => {
      if (!ok) this.favoriteItems.set(before);
    });
  }
}
