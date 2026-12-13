// What an embed page shows, whichever way it was loaded (SECURE: the signed-in viewer's own APIs; PUBLIC: the token
// endpoints). Pure functions, unit-tested in embed-view.spec.ts.

import { Dashboard, DashboardFilter, DashboardPage, DashboardReportRef, DashboardTile, Dataset } from '@core/api/models';
import { EmbedDashboard, EmbedField, EmbedHierarchy, EmbedReport } from '@core/api/share-models';
import { DashboardFilterField, filterFieldUnion } from '@features/dashboards/dashboard-common';
import { layoutPages } from '@features/dashboards/dashboard-pages';
import { DrillHierarchy, datasetHierarchies, usableHierarchies } from '@shared/query/hierarchy-drill';

export interface EmbedView {
  name: string;
  description: string | null;
  /** The dashboard's pages (a report: one page with one tile). */
  pages: DashboardPage[];
  filters: DashboardFilter[];
  reports: DashboardReportRef[];
  fields: DashboardFilterField[];
  /** Filter editors may look values up (SECURE: the viewer's own dataset access); PUBLIC embeds take typed values. */
  lookups: boolean;
  /** The hierarchies a tile may drill, by dataset id. */
  hierarchies: ReadonlyMap<number, DrillHierarchy[]>;
}

/** Fields once per name (the first dataset wins), sorted by label, like the dashboard viewer's filter bar. */
export function embedFields(fields: readonly EmbedField[]): DashboardFilterField[] {
  const byName = new Map<string, DashboardFilterField>();
  for (const f of fields) {
    if (!byName.has(f.name)) {
      byName.set(f.name, { name: f.name, label: f.label, dataType: f.dataType, masked: f.masked, datasetId: f.datasetId });
    }
  }
  return [...byName.values()].sort((a, b) => a.label.localeCompare(b.label));
}

/** Public embed hierarchies by dataset, labelled from the fields the answer lists (already cut to usable levels). */
export function embedHierarchies(hierarchies: readonly EmbedHierarchy[] | null | undefined, fields: readonly EmbedField[]): Map<number, DrillHierarchy[]> {
  const byDataset = new Map<number, DrillHierarchy[]>();
  for (const h of hierarchies ?? []) {
    const labels = new Map(fields.filter((f) => f.datasetId === h.datasetId).map((f) => [f.name, f.label] as const));
    const usable = usableHierarchies([h], labels);
    if (usable.length) byDataset.set(h.datasetId, [...(byDataset.get(h.datasetId) ?? []), ...usable]);
  }
  return byDataset;
}

export function fromPublicDashboard(e: EmbedDashboard): EmbedView {
  return {
    name: e.name,
    description: e.description,
    pages: layoutPages(e.layout),
    filters: e.filters,
    reports: e.reports,
    fields: embedFields(e.fields),
    lookups: false,
    hierarchies: embedHierarchies(e.hierarchies, e.fields),
  };
}

export function fromDashboard(d: Dashboard, datasets: readonly Dataset[]): EmbedView {
  return {
    name: d.version.name,
    description: d.version.description,
    pages: layoutPages(d.version.layout),
    filters: d.version.filters,
    reports: d.reports,
    fields: filterFieldUnion(datasets),
    lookups: true,
    hierarchies: new Map(datasets.map((ds) => [ds.id, datasetHierarchies(ds)] as const)),
  };
}

/** One report shown as a single full-width tile (so it gets the same chart, drill and states as a dashboard tile). */
export const REPORT_TILE_ID = 'report';

export function reportTile(reportId: number): DashboardTile {
  return { id: REPORT_TILE_ID, type: 'REPORT', reportId, x: 0, y: 0, w: 12, h: 8, titleOverride: null, markdown: null };
}

export function reportRef(r: Pick<EmbedReport, 'id' | 'name' | 'description' | 'datasetId' | 'visual' | 'query'>, versionNo: number | null = null): DashboardReportRef {
  return {
    reportId: r.id,
    available: true,
    unavailableReason: null,
    name: r.name,
    description: r.description,
    datasetId: r.datasetId,
    versionNo,
    visual: r.visual,
    query: r.query,
  };
}

/** The app page of the item, for "Open in EasyBI". */
export function appUrl(kind: 'dashboards' | 'reports', id: number): string {
  return `/${kind}/${id}`;
}
