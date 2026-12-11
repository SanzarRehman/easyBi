import {
  GRID_COLUMNS,
  Rect,
  bottom,
  clampRect,
  collides,
  compact,
  dropTarget,
  firstFreeSlot,
  layoutProblems,
  moveTile,
  newId,
  nudge,
  pixelsToCells,
  resizeTile,
  stackOrder,
} from './grid-layout';

const r = (id: string, x: number, y: number, w: number, h: number): Rect => ({ id, x, y, w, h });

describe('dashboard grid layout', () => {
  it('clamps tiles into the 12-column grid and height bounds', () => {
    expect(clampRect(r('a', 10, -2, 6, 0))).toEqual(r('a', 6, 0, 6, 1));
    expect(clampRect(r('a', -1, 3.4, 20, 250))).toEqual(r('a', 0, 3, 12, 100));
    expect(clampRect(r('a', 11, 0, 1, 4))).toEqual(r('a', 11, 0, 1, 4));
  });

  it('detects overlaps (touching edges do not collide)', () => {
    expect(collides(r('a', 0, 0, 6, 2), r('b', 5, 1, 6, 2))).toBeTrue();
    expect(collides(r('a', 0, 0, 6, 2), r('b', 6, 0, 6, 2))).toBeFalse();
    expect(collides(r('a', 0, 0, 6, 2), r('b', 0, 2, 6, 2))).toBeFalse();
    expect(collides(r('a', 0, 0, 6, 2), r('a', 0, 0, 6, 2))).toBeFalse();
  });

  it('compacts tiles upwards without overlaps, keeping input order', () => {
    const out = compact([r('b', 0, 10, 6, 2), r('a', 0, 4, 6, 3), r('c', 6, 7, 6, 2)]);
    expect(out.map((t) => t.id)).toEqual(['b', 'a', 'c']);
    expect(out.find((t) => t.id === 'a')!.y).toBe(0);
    expect(out.find((t) => t.id === 'b')!.y).toBe(3);
    expect(out.find((t) => t.id === 'c')!.y).toBe(0);
    expect(layoutProblems(out)).toEqual([]);
  });

  it('resolves overlaps the caller left behind', () => {
    const out = compact([r('a', 0, 0, 12, 2), r('b', 0, 1, 12, 2)]);
    expect(out[1].y).toBe(2);
  });

  it('moves a tile and pushes colliding tiles down', () => {
    const tiles = [r('a', 0, 0, 6, 2), r('b', 6, 0, 6, 2), r('c', 0, 2, 12, 2)];
    const out = moveTile(tiles, 'c', 0, 0);
    expect(out.find((t) => t.id === 'c')).toEqual(r('c', 0, 0, 12, 2));
    expect(out.find((t) => t.id === 'a')!.y).toBe(2);
    expect(out.find((t) => t.id === 'b')!.y).toBe(2);
    expect(layoutProblems(out)).toEqual([]);
    expect(tiles[2].y).toBe(2); // input untouched
  });

  it('moves sideways into free space and floats up', () => {
    const out = moveTile([r('a', 0, 0, 6, 2), r('b', 0, 2, 6, 2)], 'b', 6, 2);
    expect(out.find((t) => t.id === 'b')).toEqual(r('b', 6, 0, 6, 2));
  });

  it('clamps moves past the right edge', () => {
    expect(moveTile([r('a', 0, 0, 4, 2)], 'a', 11, 0)[0].x).toBe(8);
  });

  it('resizes within bounds and pushes neighbours below', () => {
    const out = resizeTile([r('a', 0, 0, 6, 2), r('b', 0, 2, 6, 2)], 'a', 20, 4);
    expect(out.find((t) => t.id === 'a')).toEqual(r('a', 0, 0, 12, 4));
    expect(out.find((t) => t.id === 'b')!.y).toBe(4);
    expect(resizeTile([r('a', 8, 0, 2, 2)], 'a', 10, 0)[0]).toEqual(r('a', 8, 0, 4, 1));
  });

  it('ignores unknown tiles', () => {
    const tiles = [r('a', 0, 0, 6, 2)];
    expect(moveTile(tiles, 'zz', 1, 1)).toEqual(tiles);
    expect(resizeTile(tiles, 'zz', 1, 1)).toEqual(tiles);
    expect(nudge(tiles, 'zz', 'ArrowLeft', false)).toBeNull();
  });

  it('nudges with the keyboard: arrows move, shift + arrows resize', () => {
    const tiles = [r('a', 2, 0, 4, 2)];
    expect(nudge(tiles, 'a', 'ArrowRight', false)![0]).toEqual(r('a', 3, 0, 4, 2));
    expect(nudge(tiles, 'a', 'ArrowLeft', false)![0]).toEqual(r('a', 1, 0, 4, 2));
    expect(nudge(tiles, 'a', 'ArrowDown', true)![0]).toEqual(r('a', 2, 0, 4, 3));
    expect(nudge(tiles, 'a', 'ArrowLeft', true)![0]).toEqual(r('a', 2, 0, 3, 2));
    expect(nudge(tiles, 'a', 'Enter', false)).toBeNull();
  });

  it('moves a top tile down past the tile below it (compaction would undo a one-row move)', () => {
    const tiles = [r('a', 0, 0, 6, 2), r('b', 0, 2, 6, 3)];
    const out = nudge(tiles, 'a', 'ArrowDown', false)!;
    expect(out.find((t) => t.id === 'b')!.y).toBe(0);
    expect(out.find((t) => t.id === 'a')!.y).toBe(3);
    // nothing below: stays put
    expect(nudge([r('a', 0, 0, 6, 2)], 'a', 'ArrowDown', false)![0].y).toBe(0);
  });

  it('previews where a dragged or resized tile lands', () => {
    const tiles = [r('a', 0, 0, 6, 2), r('b', 6, 0, 6, 2)];
    expect(dropTarget(tiles, 'b', 0, 5, 6, 2)).toEqual(r('b', 0, 2, 6, 2));
    expect(dropTarget(tiles, 'a', 0, 0, 8, 3)).toEqual(r('a', 0, 0, 8, 3));
    expect(dropTarget(tiles, 'zz', 0, 0, 1, 1)).toBeNull();
  });

  it('finds the first free slot for a new tile', () => {
    expect(firstFreeSlot([], 6, 4)).toEqual({ x: 0, y: 0 });
    expect(firstFreeSlot([r('a', 0, 0, 6, 4)], 6, 4)).toEqual({ x: 6, y: 0 });
    expect(firstFreeSlot([r('a', 0, 0, 12, 4)], 6, 4)).toEqual({ x: 0, y: 4 });
    expect(firstFreeSlot([r('a', 0, 0, 8, 4)], 6, 2)).toEqual({ x: 0, y: 4 });
    expect(bottom([r('a', 0, 3, 1, 4)])).toBe(7);
  });

  it('snaps pixel drags to cells', () => {
    expect(pixelsToCells(130, 60, 100, 40, 12)).toEqual({ dx: 1, dy: 1 });
    expect(pixelsToCells(-170, -20, 100, 40, 12)).toEqual({ dx: -2, dy: 0 });
    expect(pixelsToCells(10, 10, 0, 0, 0)).toEqual({ dx: 0, dy: 0 });
  });

  it('stacks in reading order for narrow screens', () => {
    expect(stackOrder([r('c', 0, 4, 1, 1), r('b', 6, 0, 1, 1), r('a', 0, 0, 1, 1)]).map((t) => t.id)).toEqual(['a', 'b', 'c']);
  });

  it('reports what the backend would reject', () => {
    expect(layoutProblems([r('a', 11, 0, 2, 1)])).toContain('Tile a: does not fit in 12 columns');
    expect(layoutProblems([r('a', 0, 0, 0, 101)])).toEqual(jasmine.arrayContaining(['Tile a: width must be 1–12', 'Tile a: height must be 1–100']));
    expect(layoutProblems([r('a', 0, 0, 2, 2), r('a', 5, 0, 2, 2)])).toContain('Duplicate tile id a');
    expect(layoutProblems([r('a', 0, 0, 2, 2), r('b', 1, 1, 2, 2)])).toContain('Tiles a and b overlap');
    expect(layoutProblems([r('a', -1, -1, GRID_COLUMNS, 1)])).toEqual(jasmine.arrayContaining(['Tile a: x must be 0–11', 'Tile a: y must not be negative']));
  });

  it('makes short unique ids', () => {
    expect(newId()).toMatch(/^t[a-z0-9]+$/);
    expect(newId('f')).not.toBe(newId('f'));
  });
});
