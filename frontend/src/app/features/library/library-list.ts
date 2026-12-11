import { Signal, computed, inject, linkedSignal, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { LibraryApi } from '@core/api/library-api.service';
import { LibraryItem, LibraryQuery } from '@core/api/models';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { FavoriteService } from './favorite.service';
import { appendPage, itemKey } from './library-items';

export type LibraryList = ReturnType<typeof libraryList>;

/**
 * A paged Library query ("Load more") with optimistic favorites. Call in an injection context. `query` should be a
 * computed signal: a new value starts over from the first page. On the Favorites tab an unstarred item disappears.
 */
export function libraryList(query: Signal<LibraryQuery>) {
  const api = inject(LibraryApi);
  const favorites = inject(FavoriteService);
  const toast = inject(ToastService);

  const first = rxResource({ request: query, loader: ({ request }) => api.list({ ...request, page: 0 }) });
  const extra = linkedSignal<LibraryQuery, LibraryItem[]>({ source: query, computation: () => [] });
  const nextPage = linkedSignal<LibraryQuery, number>({ source: query, computation: () => 1 });
  const overrides = linkedSignal<LibraryQuery, ReadonlyMap<string, boolean>>({ source: query, computation: () => new Map() });
  const loadingMore = signal(false);

  const loaded = computed(() => appendPage(first.value()?.items ?? [], extra()));
  const items = computed<LibraryItem[]>(() => {
    const changed = overrides();
    const onlyFavorites = query().tab === 'favorites';
    return loaded()
      .map((i) => (changed.has(itemKey(i)) ? { ...i, favorite: changed.get(itemKey(i))! } : i))
      .filter((i) => !onlyFavorites || i.favorite);
  });
  const total = computed(() => first.value()?.total ?? 0);
  const hasMore = computed(() => !!first.value() && loaded().length < total());

  function loadMore(): void {
    const request = query();
    const page = nextPage();
    loadingMore.set(true);
    api.list({ ...request, page, size: first.value()?.size ?? request.size }).subscribe({
      next: (result) => {
        loadingMore.set(false);
        if (query() !== request) return;
        extra.update((items) => appendPage(items, result.items));
        nextPage.set(page + 1);
      },
      error: (e: unknown) => {
        loadingMore.set(false);
        toast.error(`Couldn't load more. ${errorMessage(e)}`);
      },
    });
  }

  function setFavorite(item: LibraryItem, favorite: boolean): void {
    const key = itemKey(item);
    const change = (value: boolean) => overrides.update((m) => new Map(m).set(key, value));
    change(favorite);
    favorites.set(item.type, item.id, item.name, favorite).subscribe((ok) => {
      if (!ok) change(!favorite);
    });
  }

  return { resource: first, items, total, hasMore, loadingMore: loadingMore.asReadonly(), loadMore, setFavorite };
}
