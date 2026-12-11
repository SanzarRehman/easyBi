import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { LibraryItem, LibraryQuery, LibraryTab, LibraryType } from '@core/api/models';
import { PERSISTENT_STORAGE } from '@core/browser';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { TabItem, TabsComponent } from '@shared/components/tabs/tabs.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { debounceTime, distinctUntilChanged, map } from 'rxjs';
import { FavoriteButtonComponent } from './favorite-button.component';
import { LibraryCardComponent } from './library-card.component';
import {
  EMPTY_COPY,
  LIBRARY_TABS,
  LIBRARY_TYPES,
  TYPE_LABELS,
  TYPE_PLURALS,
  itemIcon,
  itemKey,
  itemLink,
  itemStatus,
  parseTab,
  parseType,
} from './library-items';
import { libraryList } from './library-list';

const VIEW_KEY = 'easybi.libraryView';
export const LIBRARY_PAGE_SIZE = 24;
export const SEARCH_DEBOUNCE_MS = 300;

/** Library: everything the user can open (GET /api/library) by tab and type, as cards or rows, with favorites. */
@Component({
  selector: 'eb-library',
  imports: [
    RouterLink,
    IconComponent,
    PageHeaderComponent,
    TabsComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    LibraryCardComponent,
    FavoriteButtonComponent,
    AgoPipe,
    DateTimePipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './library.component.html',
  styleUrl: './library.component.scss',
})
export class LibraryComponent {
  private readonly storage = inject(PERSISTENT_STORAGE);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  /** Query params (`?tab=favorites&type=report`), bound by the router. */
  readonly tab = input<string | undefined>();
  readonly type = input<string | undefined>();

  protected readonly tabs: TabItem[] = [...LIBRARY_TABS];
  protected readonly types = LIBRARY_TYPES;
  protected readonly typeLabels = TYPE_LABELS;
  protected readonly typePlurals = TYPE_PLURALS;
  protected readonly icon = itemIcon;
  protected readonly link = itemLink;
  protected readonly status = itemStatus;
  protected readonly key = itemKey;

  protected readonly activeTab = computed(() => parseTab(this.tab()));
  protected readonly activeType = computed(() => parseType(this.type()));
  protected readonly search = signal('');
  private readonly q = toSignal(
    toObservable(this.search).pipe(
      debounceTime(SEARCH_DEBOUNCE_MS),
      map((s) => s.trim()),
      distinctUntilChanged(),
    ),
    { initialValue: '' },
  );
  protected readonly view = signal<'grid' | 'list'>(this.storage.getItem(VIEW_KEY) === 'list' ? 'list' : 'grid');

  private readonly query = computed<LibraryQuery>(() => ({
    tab: this.activeTab(),
    type: this.activeType(),
    q: this.q() || null,
    size: LIBRARY_PAGE_SIZE,
  }));
  protected readonly list = libraryList(this.query);
  protected readonly filtered = computed(() => !!this.q() || !!this.activeType());
  protected readonly empty = computed(() => EMPTY_COPY[this.activeTab()]);

  constructor() {
    effect(() => this.storage.setItem(VIEW_KEY, this.view()));
  }

  selectTab(tab: string): void {
    this.navigate({ tab: tab as LibraryTab });
  }

  selectType(type: LibraryType | null): void {
    this.navigate({ type: type ? type.toLowerCase() : null });
  }

  clearFilters(): void {
    this.search.set('');
    this.selectType(null);
  }

  protected favorite(item: LibraryItem, favorite: boolean): void {
    this.list.setFavorite(item, favorite);
  }

  private navigate(queryParams: Record<string, string | null>): void {
    void this.router.navigate([], { relativeTo: this.route, queryParams, queryParamsHandling: 'merge', replaceUrl: true });
  }
}
