// Dashboard pages (tabs), as pure functions: reading a layout of either shape, and the editor's page operations.
// Tile ids stay unique across pages (cross-filters, drills and results are keyed by tile id).

import { DashboardLayout, DashboardPage, DashboardTile } from '@core/api/models';
import { firstFreeSlot, newId } from './grid-layout';

export const MAX_PAGES = 20;
export const MAX_PAGE_NAME = 100;
export const FIRST_PAGE_ID = 'page-1';

/** The pages of a layout: `pages`, or the tiles of a layout saved before pages as one page; never empty. */
export function layoutPages(layout: DashboardLayout | null | undefined): DashboardPage[] {
  if (layout?.pages?.length) return layout.pages.map((p) => ({ ...p, tiles: p.tiles ?? [] }));
  return [{ id: FIRST_PAGE_ID, name: 'Page 1', tiles: layout?.tiles ?? [] }];
}

/** Every tile of a layout, page after page. */
export function allTiles(layout: DashboardLayout | null | undefined): DashboardTile[] {
  return layoutPages(layout).flatMap((p) => p.tiles);
}

/** The page with this id, else the first page. */
export function pageOf(pages: readonly DashboardPage[], id: string | null | undefined): DashboardPage {
  return pages.find((p) => p.id === id) ?? pages[0];
}

/** "Page N" with the first N no page is named yet. */
export function newPageName(pages: readonly DashboardPage[]): string {
  const names = new Set(pages.map((p) => p.name.trim().toLowerCase()));
  let n = pages.length + 1;
  while (names.has(`page ${n}`)) n++;
  return `Page ${n}`;
}

function pageId(pages: readonly DashboardPage[]): string {
  const ids = new Set(pages.map((p) => p.id));
  let id = newId('p');
  while (ids.has(id)) id = newId('p');
  return id;
}

/** A new empty page at the end (unchanged when the page limit is reached). */
export function addPage(pages: readonly DashboardPage[], name = newPageName(pages)): DashboardPage[] {
  if (pages.length >= MAX_PAGES) return [...pages];
  return [...pages, { id: pageId(pages), name, tiles: [] }];
}

export function renamePage(pages: readonly DashboardPage[], id: string, name: string): DashboardPage[] {
  const trimmed = name.trim().slice(0, MAX_PAGE_NAME);
  if (!trimmed) return [...pages];
  return pages.map((p) => (p.id === id ? { ...p, name: trimmed } : p));
}

/** Moves a page one place left (-1) or right (+1). */
export function movePage(pages: readonly DashboardPage[], id: string, delta: -1 | 1): DashboardPage[] {
  const from = pages.findIndex((p) => p.id === id);
  const to = from + delta;
  if (from < 0 || to < 0 || to >= pages.length) return [...pages];
  const next = [...pages];
  [next[from], next[to]] = [next[to], next[from]];
  return next;
}

/** A copy of a page right after it, its tiles with new ids; `copyName` names it. */
export function duplicatePage(pages: readonly DashboardPage[], id: string, copyName?: string): DashboardPage[] {
  const index = pages.findIndex((p) => p.id === id);
  if (index < 0 || pages.length >= MAX_PAGES) return [...pages];
  const source = pages[index];
  const taken = new Set(pages.flatMap((p) => p.tiles.map((t) => t.id)));
  const tiles = source.tiles.map((t) => {
    let tileId = newId();
    while (taken.has(tileId)) tileId = newId();
    taken.add(tileId);
    return { ...t, id: tileId };
  });
  const copy: DashboardPage = { id: pageId(pages), name: (copyName ?? `${source.name} (copy)`).slice(0, MAX_PAGE_NAME), tiles };
  return [...pages.slice(0, index + 1), copy, ...pages.slice(index + 1)];
}

/** Removes a page; the last page cannot go. */
export function deletePage(pages: readonly DashboardPage[], id: string): DashboardPage[] {
  if (pages.length <= 1) return [...pages];
  return pages.filter((p) => p.id !== id);
}

/** Moves a tile to another page, at the first free place of the same size there. */
export function moveTileToPage(pages: readonly DashboardPage[], tileId: string, toPageId: string): DashboardPage[] {
  const from = pages.find((p) => p.tiles.some((t) => t.id === tileId));
  const to = pages.find((p) => p.id === toPageId);
  if (!from || !to || from.id === to.id) return [...pages];
  const tile = from.tiles.find((t) => t.id === tileId)!;
  const slot = firstFreeSlot(to.tiles, tile.w, tile.h);
  return pages.map((p) => {
    if (p.id === from.id) return { ...p, tiles: p.tiles.filter((t) => t.id !== tileId) };
    if (p.id === to.id) return { ...p, tiles: [...p.tiles, { ...tile, ...slot }] };
    return p;
  });
}
