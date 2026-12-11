// Dashboard grid math: a 12-column grid with unit rows. Matches the backend's constraints (x 0–11, w 1–12,
// x + w ≤ 12, h 1–100). Moving or resizing a tile pushes colliding tiles down, then everything floats up
// ("vertical compaction"), so the layout never has overlaps or holes. Pure functions; tiles are never mutated.

export const GRID_COLUMNS = 12;
export const MIN_H = 1;
export const MAX_H = 100;
export const MAX_Y = 10_000;

export interface Rect {
  id: string;
  x: number;
  y: number;
  w: number;
  h: number;
}

const clampNumber = (value: number, min: number, max: number) => Math.min(max, Math.max(min, Math.round(value)));

/** The tile moved / sized into the grid's bounds. */
export function clampRect<T extends Rect>(tile: T): T {
  const w = clampNumber(tile.w, 1, GRID_COLUMNS);
  return {
    ...tile,
    w,
    x: clampNumber(tile.x, 0, GRID_COLUMNS - w),
    h: clampNumber(tile.h, MIN_H, MAX_H),
    y: clampNumber(tile.y, 0, MAX_Y),
  };
}

export function collides(a: Rect, b: Rect): boolean {
  return a.id !== b.id && a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
}

/** Bottom edge of the layout (first free row). */
export function bottom(tiles: readonly Rect[]): number {
  return tiles.reduce((max, t) => Math.max(max, t.y + t.h), 0);
}

function byPosition(a: Rect, b: Rect): number {
  return a.y - b.y || a.x - b.x;
}

/** Floats every tile up as far as it goes without overlapping the ones above it. */
export function compact<T extends Rect>(tiles: readonly T[]): T[] {
  const placed: T[] = [];
  for (const tile of [...tiles].sort(byPosition)) {
    let y = tile.y;
    while (y > 0 && !placed.some((p) => collides({ ...tile, y: y - 1 }, p))) {
      y--;
    }
    // A tile may sit below an overlap left by the caller: move it below whatever it hits.
    let candidate = { ...tile, y };
    let hit = placed.find((p) => collides(candidate, p));
    while (hit) {
      candidate = { ...candidate, y: hit.y + hit.h };
      hit = placed.find((p) => collides(candidate, p));
    }
    placed.push(candidate);
  }
  const order = new Map(tiles.map((t, i) => [t.id, i]));
  return placed.sort((a, b) => order.get(a.id)! - order.get(b.id)!);
}

/** Pushes tiles that collide with `fixed` down below it (cascading), then compacts. */
function settle<T extends Rect>(tiles: readonly T[], fixed: T): T[] {
  const others = tiles.filter((t) => t.id !== fixed.id).sort(byPosition);
  const placed: T[] = [fixed];
  for (const tile of others) {
    let candidate = tile;
    let hit = placed.find((p) => collides(candidate, p));
    while (hit) {
      candidate = { ...candidate, y: hit.y + hit.h };
      hit = placed.find((p) => collides(candidate, p));
    }
    placed.push(candidate);
  }
  // Compact around the fixed tile: it keeps its row, the others float up.
  const result = compactAround(placed, fixed.id);
  const order = new Map(tiles.map((t, i) => [t.id, i]));
  return result.sort((a, b) => order.get(a.id)! - order.get(b.id)!);
}

function compactAround<T extends Rect>(tiles: T[], fixedId: string): T[] {
  const fixed = tiles.find((t) => t.id === fixedId)!;
  const placed: T[] = [fixed];
  for (const tile of tiles.filter((t) => t.id !== fixedId).sort(byPosition)) {
    let y = tile.y;
    while (y > 0 && !placed.some((p) => collides({ ...tile, y: y - 1 }, p))) {
      y--;
    }
    let candidate = { ...tile, y };
    let hit = placed.find((p) => collides(candidate, p));
    while (hit) {
      candidate = { ...candidate, y: hit.y + hit.h };
      hit = placed.find((p) => collides(candidate, p));
    }
    placed.push(candidate);
  }
  // The fixed tile itself may float up into space freed above it.
  return compact(placed);
}

export function moveTile<T extends Rect>(tiles: readonly T[], id: string, x: number, y: number): T[] {
  const tile = tiles.find((t) => t.id === id);
  if (!tile) return [...tiles];
  return settle(tiles, clampRect({ ...tile, x, y }));
}

export function resizeTile<T extends Rect>(tiles: readonly T[], id: string, w: number, h: number): T[] {
  const tile = tiles.find((t) => t.id === id);
  if (!tile) return [...tiles];
  const width = clampNumber(w, 1, GRID_COLUMNS - tile.x);
  return settle(tiles, clampRect({ ...tile, w: width, h }));
}

/** Keyboard: arrow keys move by one cell, shift + arrows resize. */
export function nudge<T extends Rect>(tiles: readonly T[], id: string, key: string, resize: boolean): T[] | null {
  const tile = tiles.find((t) => t.id === id);
  if (!tile) return null;
  const d: Record<string, [number, number]> = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] };
  const delta = d[key];
  if (!delta) return null;
  if (resize) return resizeTile(tiles, id, tile.w + delta[0], tile.h + delta[1]);
  // With vertical compaction a one-row move down is undone (the tile floats back up): keep going until the tile
  // passes the next tile below it, or there is nothing left to pass.
  const limit = delta[1] > 0 ? bottom(tiles) : 1;
  let result = moveTile(tiles, id, tile.x + delta[0], tile.y + delta[1]);
  for (let step = 2; step <= limit && delta[1] > 0 && samePlace(result, tile); step++) {
    result = moveTile(tiles, id, tile.x, tile.y + step);
  }
  return result;
}

function samePlace(tiles: readonly Rect[], tile: Rect): boolean {
  const now = tiles.find((t) => t.id === tile.id);
  return !!now && now.x === tile.x && now.y === tile.y;
}

/** Where a tile ends up if dropped at (x, y), after collisions and compaction (for the drag preview). */
export function dropTarget(tiles: readonly Rect[], id: string, x: number, y: number, w: number, h: number): Rect | null {
  const tile = tiles.find((t) => t.id === id);
  if (!tile) return null;
  const sized = w !== tile.w || h !== tile.h ? resizeTile(tiles, id, w, h) : moveTile(tiles, id, x, y);
  return sized.find((t) => t.id === id) ?? null;
}

/** Where a new w × h tile goes: the first gap, scanning rows top to bottom, else below everything. */
export function firstFreeSlot(tiles: readonly Rect[], w: number, h: number): { x: number; y: number } {
  const width = clampNumber(w, 1, GRID_COLUMNS);
  const end = bottom(tiles);
  for (let y = 0; y <= end; y++) {
    for (let x = 0; x + width <= GRID_COLUMNS; x++) {
      const probe = { id: '\u0000probe', x, y, w: width, h };
      if (!tiles.some((t) => collides(probe, t))) return { x, y };
    }
  }
  return { x: 0, y: end };
}

/** Grid cell delta for a pointer movement in pixels (snaps to the nearest cell). */
export function pixelsToCells(dx: number, dy: number, cellWidth: number, rowHeight: number, gap: number): { dx: number; dy: number } {
  const colStep = cellWidth + gap;
  const rowStep = rowHeight + gap;
  return {
    dx: colStep > 0 ? Math.round(dx / colStep) || 0 : 0,
    dy: rowStep > 0 ? Math.round(dy / rowStep) || 0 : 0,
  };
}

/** Reading order for narrow screens (one column): top to bottom, left to right. */
export function stackOrder<T extends Rect>(tiles: readonly T[]): T[] {
  return [...tiles].sort(byPosition);
}

/** Problems the backend would reject, or an empty list. */
export function layoutProblems(tiles: readonly Rect[]): string[] {
  const problems: string[] = [];
  const ids = new Set<string>();
  for (const t of tiles) {
    if (ids.has(t.id)) problems.push(`Duplicate tile id ${t.id}`);
    ids.add(t.id);
    if (t.x < 0 || t.x > GRID_COLUMNS - 1) problems.push(`Tile ${t.id}: x must be 0–11`);
    if (t.w < 1 || t.w > GRID_COLUMNS) problems.push(`Tile ${t.id}: width must be 1–12`);
    if (t.x + t.w > GRID_COLUMNS) problems.push(`Tile ${t.id}: does not fit in 12 columns`);
    if (t.h < MIN_H || t.h > MAX_H) problems.push(`Tile ${t.id}: height must be 1–100`);
    if (t.y < 0) problems.push(`Tile ${t.id}: y must not be negative`);
  }
  for (let i = 0; i < tiles.length; i++) {
    for (let j = i + 1; j < tiles.length; j++) {
      if (collides(tiles[i], tiles[j])) problems.push(`Tiles ${tiles[i].id} and ${tiles[j].id} overlap`);
    }
  }
  return problems;
}

/** A short random tile / filter id. */
export function newId(prefix = 't'): string {
  return `${prefix}${Math.random().toString(36).slice(2, 9)}`;
}
