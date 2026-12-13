/**
 * Where a tall snapshot is cut into pages. Prefers a cut just below a tile (a "break candidate") so a visual is not
 * split, and cuts at the full page height only when no tile ends on the page.
 *
 * @param total snapshot height (px)
 * @param page height that fits on one page (px)
 * @param candidates y positions (px) where a cut does not split a tile, e.g. the bottoms of tiles
 * @returns the [start, end) ranges of each page
 */
export function pageSlices(total: number, page: number, candidates: readonly number[] = []): [number, number][] {
  const slices: [number, number][] = [];
  if (total <= 0 || page <= 0) return slices;
  const sorted = [...new Set(candidates.map((c) => Math.round(c)))].sort((a, b) => a - b);
  let start = 0;
  while (start < total) {
    let end = Math.min(total, start + page);
    if (end < total) {
      // The latest tile bottom on this page, if it leaves at least a third of the page used.
      const best = sorted.filter((c) => c > start + page / 3 && c <= end).pop();
      if (best !== undefined) end = best;
    }
    slices.push([start, end]);
    start = end;
  }
  return slices;
}
