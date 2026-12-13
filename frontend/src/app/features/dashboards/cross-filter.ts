// Cross-filtering on a dashboard (Power BI style), as pure functions. Clicking a data point selects its dimension
// values on that tile; every other tile whose dataset has a field of the same name is filtered by them (the backend
// applies a selection's filters per field, like dashboard filters, and never to the tile it was made on). One
// selection per tile; selections of different tiles and the dashboard filters are AND-ed. Not saved.

import { DashboardCrossFilter, QueryFilter } from '@core/api/models';
import { categoryLabel } from '@shared/charts/chart-options';
import { ChartPoint, PointKey, pointFilters, pointKey, sameKey } from '@shared/charts/chart-points';
import { isoDate } from '@shared/query/drill';

export interface TileSelection {
  tileId: string;
  points: ChartPoint[];
}

/**
 * Applies a click on `point` of tile `tileId`. A plain click selects only that point, or clears the tile's selection
 * when it was the only point selected; an additive (Ctrl/Cmd) click adds the point, or removes it when already there.
 */
export function selectPoint(list: readonly TileSelection[], tileId: string, point: ChartPoint, additive: boolean): TileSelection[] {
  const key = pointKey(point);
  const current = list.find((s) => s.tileId === tileId);
  const has = !!current?.points.some((p) => sameKey(pointKey(p), key));
  let points: ChartPoint[];
  if (!additive) points = has && current!.points.length === 1 ? [] : [point];
  else points = has ? current!.points.filter((p) => !sameKey(pointKey(p), key)) : [...(current?.points ?? []), point];
  if (!points.length) return clearSelection(list, tileId);
  return current ? list.map((s) => (s.tileId === tileId ? { tileId, points } : s)) : [...list, { tileId, points }];
}

export function clearSelection(list: readonly TileSelection[], tileId: string): TileSelection[] {
  return list.filter((s) => s.tileId !== tileId);
}

export function isPointSelected(list: readonly TileSelection[], tileId: string, point: ChartPoint): boolean {
  const key = pointKey(point);
  return !!list.find((s) => s.tileId === tileId)?.points.some((p) => sameKey(pointKey(p), key));
}

/** The keys of a tile's selected points (for highlighting on the source tile). */
export function selectedKeys(list: readonly TileSelection[], tileId: string): PointKey[] {
  return (list.find((s) => s.tileId === tileId)?.points ?? []).map(pointKey);
}

export function selectionFilters(selection: TileSelection): QueryFilter[] {
  return pointFilters(selection.points.flatMap((p) => p.values));
}

/** What the run request carries: one cross-filter per tile selection. */
export function toCrossFilters(list: readonly TileSelection[]): DashboardCrossFilter[] {
  return list.map((s) => ({ sourceTileId: s.tileId, filters: selectionFilters(s) })).filter((c) => c.filters.length > 0);
}

/** The filters a tile gets from the selections made on other tiles (for "Show details" on that tile). */
export function filtersFromOtherTiles(list: readonly TileSelection[], tileId: string): QueryFilter[] {
  return list.filter((s) => s.tileId !== tileId).flatMap(selectionFilters);
}

/** Dataset field names of a selection. */
export function selectionFields(selection: TileSelection): string[] {
  const fields = selection.points.flatMap((p) => p.values.map((v) => v.column.field)).filter((f): f is string => !!f);
  return [...new Set(fields)];
}

/**
 * Chip text: "State: TX, CA" per field, fields joined by " · ". Several periods of a date read as a range, since
 * they filter from the first to the last ("Mar 2026 – May 2026").
 */
export function selectionLabel(selection: TileSelection): string {
  const groups = new Map<string, { label: string; values: string[]; dates: string[]; grain: string | null }>();
  for (const v of selection.points.flatMap((p) => p.values)) {
    const field = v.column.field ?? v.column.name;
    const g = groups.get(field) ?? { label: fieldLabel(v.column.label), values: [], dates: [], grain: null };
    const text = categoryLabel(v.value, v.column);
    if (!g.values.includes(text)) g.values.push(text);
    const date = v.column.timeGrain && !v.column.masked ? isoDate(v.value) : null;
    if (date) {
      g.dates.push(date);
      g.grain = v.column.timeGrain;
    }
    groups.set(field, g);
  }
  return [...groups.values()]
    .map((g) => {
      if (g.dates.length > 1 && g.dates.length === g.values.length) {
        const sorted = [...g.dates].sort();
        const first = selection.points.flatMap((p) => p.values).find((v) => isoDate(v.value) === sorted[0])!;
        const last = selection.points.flatMap((p) => p.values).find((v) => isoDate(v.value) === sorted[sorted.length - 1])!;
        return `${g.label}: ${categoryLabel(first.value, first.column)} – ${categoryLabel(last.value, last.column)}`;
      }
      return `${g.label}: ${g.values.join(', ')}`;
    })
    .join(' · ');
}

/** "Order date (Month)" reads as "Order date" in a chip: the value already shows the grain. */
function fieldLabel(label: string): string {
  return label.replace(/ \((Day|Week|Month|Quarter|Year)\)$/, '');
}

/**
 * Selections of other tiles that do not reach this tile because its dataset lacks (or hides) one of their fields:
 * the chip texts, for a "not filtered by" hint. Null field names (dataset unknown) give no hint.
 */
export function unfilteredBy(list: readonly TileSelection[], tileId: string, fieldNames: ReadonlySet<string> | null): string[] {
  if (!fieldNames) return [];
  return list.filter((s) => s.tileId !== tileId && selectionFields(s).some((f) => !fieldNames.has(f))).map(selectionLabel);
}
