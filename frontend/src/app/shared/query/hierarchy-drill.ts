// Drill down and up a dataset hierarchy (Category → Subcategory → Product), as pure functions, like the date drill
// in drill.ts. A visual grouped by a level of a hierarchy can be re-run at the next level for one clicked value
// ("Furniture"), or expanded to the next level for every value. The backend takes the level as `drill.hierarchy` +
// `drill.level` and the values drilled into as ordinary EQ (or IS_NULL) filters, so they are checked like any filter.

import { CellValue, Dataset, DatasetHierarchy, QueryDefinition, QueryFilter, VisualSpec } from '@core/api/models';

/** A hierarchy as the drill uses it: its levels and, optionally, their labels for the breadcrumb. */
export interface DrillHierarchy extends DatasetHierarchy {
  labels?: string[];
}

/** A value picked at one level (null `pick`: the level was expanded without picking). */
export interface HierarchyPick {
  field: string;
  value: CellValue;
  label: string;
}

export interface HierarchyLevel {
  /** Index of the level shown in `fields`. */
  index: number;
  pick: HierarchyPick | null;
}

/** Per visual drill state on a hierarchy: `levels[0]` is the report's own level; the last one is shown. */
export interface HierarchyDrillState {
  kind: 'hierarchy';
  /** The report's own dimension field. */
  field: string;
  /** Its result column (a dimension without a grain is named after its field). */
  baseColumn: string;
  hierarchy: string;
  fields: string[];
  labels: string[];
  /** The query's other dimensions: a level already grouped by cannot be drilled to. */
  blocked: string[];
  levels: HierarchyLevel[];
}

/** The drill state for a dimension that is a level (not the last) of one of `hierarchies`, or null. */
export function initialHierarchyDrill(query: QueryDefinition, field: string, hierarchies: readonly DrillHierarchy[]): HierarchyDrillState | null {
  const blocked = query.dimensions.map((d) => d.field).filter((f) => f !== field);
  for (const h of hierarchies) {
    const index = h.levels.indexOf(field);
    if (index < 0 || index >= h.levels.length - 1) continue;
    return {
      kind: 'hierarchy',
      field,
      baseColumn: field,
      hierarchy: h.name,
      fields: [...h.levels],
      labels: h.levels.map((l, i) => h.labels?.[i] || l),
      blocked,
      levels: [{ index, pick: null }],
    };
  }
  return null;
}

function current(state: HierarchyDrillState): HierarchyLevel {
  return state.levels[state.levels.length - 1];
}

/** The field (and result column) of the level shown. */
export function hierarchyColumn(state: HierarchyDrillState): string {
  return state.fields[current(state).index];
}

export function hierarchyCanDown(state: HierarchyDrillState): boolean {
  const next = state.fields[current(state).index + 1];
  return next !== undefined && !state.blocked.includes(next);
}

/** The next level, limited to the clicked value; null at the last level or without a value. */
export function hierarchyDown(state: HierarchyDrillState, value: CellValue | undefined): HierarchyDrillState | null {
  if (!hierarchyCanDown(state) || value === undefined || value === null) return null;
  const level = current(state);
  const pick: HierarchyPick = { field: state.fields[level.index], value, label: String(value) };
  return { ...state, levels: [...state.levels, { index: level.index + 1, pick }] };
}

/** The next level for every value shown (keeps the values picked so far). */
export function hierarchyExpand(state: HierarchyDrillState): HierarchyDrillState | null {
  if (!hierarchyCanDown(state)) return null;
  return { ...state, levels: [...state.levels, { index: current(state).index + 1, pick: null }] };
}

/** The filters of the values picked so far. */
export function hierarchyFilters(state: HierarchyDrillState): QueryFilter[] {
  return state.levels
    .map((l) => l.pick)
    .filter((p): p is HierarchyPick => !!p)
    .map((p) => ({ field: p.field, operator: 'EQ', values: [p.value as string | number | boolean] }));
}

/** What to send for the level shown: null at the report's own level. */
export function hierarchyRequest(state: HierarchyDrillState): { field: string; hierarchy: string; level: string; filters: QueryFilter[] } | null {
  if (state.levels.length <= 1) return null;
  return { field: state.field, hierarchy: state.hierarchy, level: hierarchyColumn(state), filters: hierarchyFilters(state) };
}

/** "All › Furniture › Chairs" (with "› by Product" when the last step expanded without picking). */
export function hierarchyTrail(state: HierarchyDrillState): string {
  if (state.levels.length <= 1) return '';
  const parts = ['All', ...state.levels.map((l) => l.pick?.label).filter((l): l is string => !!l)];
  if (!current(state).pick) parts.push(`by ${state.labels[current(state).index]}`);
  return parts.join(' › ');
}

/** The visual with its wells pointing at the level shown, so the chart finds the drilled result column. */
export function hierarchyVisual(visual: VisualSpec, state: HierarchyDrillState): VisualSpec {
  if (state.levels.length <= 1) return visual;
  const wells = visual.options?.['wells'];
  if (!wells || typeof wells !== 'object') return visual;
  const to = hierarchyColumn(state);
  const patch = (items: unknown) =>
    Array.isArray(items)
      ? items.map((item: { field?: string | null; timeGrain?: unknown } | null) =>
          item && item.field === state.field && !item.timeGrain ? { ...item, field: to } : item,
        )
      : items;
  const w = wells as Record<string, unknown>;
  return { ...visual, options: { ...visual.options, wells: { ...w, category: patch(w['category']), series: patch(w['series']) } } };
}

/**
 * The hierarchies of a dataset the caller can drill along: each cut before its first level hidden from them (or no
 * longer a field), kept when two levels or more remain, with the fields' labels.
 */
export function datasetHierarchies(dataset: Pick<Dataset, 'fields' | 'calculatedFields' | 'hierarchies'> | null | undefined): DrillHierarchy[] {
  if (!dataset?.hierarchies?.length) return [];
  const usable = new Map<string, string>();
  dataset.fields.filter((f) => f.access !== 'HIDDEN').forEach((f) => usable.set(f.name, f.label || f.name));
  (dataset.calculatedFields ?? []).filter((c) => c.access !== 'HIDDEN' && !c.error).forEach((c) => usable.set(c.name, c.label || c.name));
  return usableHierarchies(dataset.hierarchies, usable);
}

/** As `datasetHierarchies`, for the hierarchies and fields an embed answer lists (labels by field name). */
export function usableHierarchies(hierarchies: readonly DatasetHierarchy[], labels: ReadonlyMap<string, string>): DrillHierarchy[] {
  const result: DrillHierarchy[] = [];
  for (const h of hierarchies) {
    const levels: string[] = [];
    for (const l of h.levels) {
      if (!labels.has(l)) break;
      levels.push(l);
    }
    if (levels.length >= 2) result.push({ name: h.name, levels, labels: levels.map((l) => labels.get(l)!) });
  }
  return result;
}
