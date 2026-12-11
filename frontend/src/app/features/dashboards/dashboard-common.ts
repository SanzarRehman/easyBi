// Helpers shared by the dashboard list, viewer and editor: permissions, filter field metadata, filter conversion.
// Pure functions (no Angular), unit-tested in dashboard-common.spec.ts.

import { Dataset, DashboardFilter, DashboardReportRef, DashboardTile, FilterValue, MemberRole, QueryFilter } from '@core/api/models';
import { FilterField } from '@shared/query/filter-editor.component';
import { isFilterComplete } from '@shared/query/filter-rules';

/** Workspace contributors and admins (and platform admins) edit dashboards. */
export function canEditDashboard(myRole: MemberRole | null | undefined, platformAdmin: boolean): boolean {
  return platformAdmin || myRole === 'ADMIN' || myRole === 'CONTRIBUTOR';
}

/** Workspace admins (and platform admins) publish, unpublish and delete. */
export function canAdminDashboard(myRole: MemberRole | null | undefined, platformAdmin: boolean): boolean {
  return platformAdmin || myRole === 'ADMIN';
}

/** A filter field plus the dataset to look its values up in. */
export interface DashboardFilterField extends FilterField {
  datasetId: number;
}

/**
 * Every visible field across the tile datasets, once per name (the first dataset that has it wins), sorted by
 * label. Hidden fields are left out; masked fields are kept (they can only be tested for empty values).
 */
export function filterFieldUnion(datasets: readonly Dataset[]): DashboardFilterField[] {
  const byName = new Map<string, DashboardFilterField>();
  for (const ds of datasets) {
    for (const f of ds.fields) {
      if (f.access === 'HIDDEN' || byName.has(f.name)) continue;
      byName.set(f.name, { name: f.name, label: f.label, dataType: f.dataType, masked: f.access === 'MASKED', datasetId: ds.id });
    }
  }
  return [...byName.values()].sort((a, b) => a.label.localeCompare(b.label));
}

/** The field a dashboard filter uses, labelled with the filter's own label; a TEXT stand-in when no dataset has it. */
export function fieldForFilter(filter: DashboardFilter, union: readonly DashboardFilterField[]): DashboardFilterField | null {
  const found = union.find((f) => f.name === filter.field);
  if (!found) return null;
  return filter.label ? { ...found, label: filter.label } : found;
}

export function toQueryFilter(filter: DashboardFilter): QueryFilter {
  return { field: filter.field, operator: filter.operator, values: [...filter.values] };
}

export function withQueryFilter(filter: DashboardFilter, query: QueryFilter): DashboardFilter {
  return { ...filter, field: query.field, operator: query.operator, values: [...query.values] };
}

/**
 * Filters to send with a run: the backend skips filters without values; half-filled ones (e.g. BETWEEN with
 * one value) would fail the whole run, so they are held back until complete.
 */
export function runnableFilters(filters: readonly DashboardFilter[], union: readonly DashboardFilterField[]): DashboardFilter[] {
  return filters.filter((f) => {
    if (!f.values.length) return true;
    const field = union.find((u) => u.name === f.field);
    return isFilterComplete(f, field?.dataType ?? 'TEXT');
  });
}

/** Distinct dataset ids of the available report tiles. */
export function tileDatasetIds(reports: readonly DashboardReportRef[]): number[] {
  return [...new Set(reports.filter((r) => r.available && r.datasetId !== null).map((r) => r.datasetId as number))];
}

export function tileTitle(tile: DashboardTile, report: DashboardReportRef | undefined | null): string {
  if (tile.titleOverride) return tile.titleOverride;
  if (tile.type === 'TEXT') return 'Text';
  return report?.name ?? `Report ${tile.reportId}`;
}

export function sameValues(a: readonly FilterValue[], b: readonly FilterValue[]): boolean {
  return a.length === b.length && a.every((v, i) => v === b[i]);
}

/** Status text of a dashboard list item / dashboard. */
export function statusLabel(item: { publishedVersionNo: number | null; latestVersionNo: number }): string {
  return item.publishedVersionNo === null ? 'Draft' : `Published v${item.publishedVersionNo}`;
}
