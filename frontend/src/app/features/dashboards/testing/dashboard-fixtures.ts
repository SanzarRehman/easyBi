// Test data and fakes for the dashboard specs.
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { AiFeature } from '@core/api/models';
import { DialogRef } from '@angular/cdk/dialog';
import { signal } from '@angular/core';
import { Dashboard, DashboardRun, Dataset, DatasetField, DrillThroughTarget, QueryResult, Role } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { Observable, of } from 'rxjs';

export const RESULT: QueryResult = {
  datasetId: 2,
  columns: [
    { name: 'proc_name', label: 'Process', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: 'proc_name', aggregation: null, timeGrain: null },
    { name: 'row_count', label: 'Rows', role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: null, aggregation: 'COUNT', timeGrain: null },
  ],
  rows: [['Alpha', 3]],
  rowCount: 1,
  truncated: true,
  warnings: ["Filter on 'x' skipped"],
  appliedSecurity: { rowFilters: [], maskedFields: [], noRows: false, noRowsReason: null },
  sql: null,
  elapsedMillis: 3,
  executedAt: '2026-12-01T00:00:00Z',
};

export function dashboard(patch: Partial<Dashboard> = {}): Dashboard {
  return {
    id: 1,
    workspaceId: 5,
    myRole: 'ADMIN',
    version: {
      id: 7,
      versionNo: 2,
      name: 'Ops overview',
      description: 'Daily numbers',
      layout: {
        tiles: [
          { id: 't1', type: 'REPORT', reportId: 10, x: 0, y: 0, w: 6, h: 4, titleOverride: null, markdown: null },
          { id: 't2', type: 'REPORT', reportId: 11, x: 6, y: 0, w: 6, h: 4, titleOverride: 'Secret', markdown: null },
          { id: 't3', type: 'TEXT', reportId: null, x: 0, y: 4, w: 12, h: 2, titleOverride: null, markdown: '# Hello **team**' },
          { id: 't4', type: 'REPORT', reportId: 12, x: 0, y: 6, w: 4, h: 3, titleOverride: null, markdown: null },
        ],
      },
      filters: [{ id: 'f1', label: 'Process', field: 'proc_name', operator: 'IN', values: [], appliesTo: null }],
      note: null,
      createdBy: 'bi.admin',
      createdAt: '2026-12-01T00:00:00Z',
      published: false,
    },
    latestVersionNo: 2,
    publishedVersionNo: 1,
    reports: [
      { reportId: 10, available: true, unavailableReason: null, name: 'Tasks', description: null, datasetId: 2, versionNo: 1, visual: { type: 'TABLE', options: { v: 1 } }, query: null },
      { reportId: 11, available: true, unavailableReason: null, name: 'Secret report', description: null, datasetId: 2, versionNo: 1, visual: { type: 'TABLE', options: {} }, query: null },
      { reportId: 12, available: false, unavailableReason: 'The report was deleted', name: null, description: null, datasetId: null, versionNo: null, visual: null, query: null },
    ],
    createdBy: 'bi.admin',
    createdAt: '2026-12-01T00:00:00Z',
    updatedBy: 'bi.admin',
    updatedAt: '2026-12-01T00:00:00Z',
    publishedBy: null,
    publishedAt: null,
    ...patch,
  };
}

export const RUN: DashboardRun = {
  dashboardId: 1,
  versionNo: 2,
  tiles: [
    { tileId: 't1', reportId: 10, result: RESULT, errorStatus: null, error: null },
    { tileId: 't2', reportId: 11, result: null, errorStatus: 403, error: "You do not have access to field 'salary'" },
  ],
  elapsedMillis: 5,
  executedAt: '2026-12-01T00:00:00Z',
};

function field(name: string, label: string, patch: Partial<DatasetField> = {}): DatasetField {
  return {
    name,
    tableAlias: 't',
    column: name,
    label,
    description: null,
    role: 'DIMENSION',
    aggregation: 'NONE',
    format: 'TEXT',
    dataType: 'TEXT',
    sourceType: 'text',
    columnExists: true,
    access: 'VISIBLE',
    ...patch,
  };
}

export function dataset(id = 2, fields: DatasetField[] = [field('proc_name', 'Process name'), field('created', 'Created', { dataType: 'DATE' }), field('salary', 'Salary', { access: 'HIDDEN' })]): Dataset {
  return {
    id,
    workspaceId: 5,
    name: `Dataset ${id}`,
    description: null,
    status: 'PUBLISHED',
    revision: 1,
    myRole: 'ADMIN',
    tables: [],
    fields,
    warnings: [],
    createdBy: 'a',
    createdAt: '',
    updatedBy: 'a',
    updatedAt: '',
    publishedBy: null,
    publishedAt: null,
  };
}

export { field as datasetField };

/** AuthService stand-in with the given global roles. */
export function fakeAuth(roles: Role[]) {
  return {
    roles: signal(roles),
    user: signal({ id: 1, username: 'u', displayName: 'U', roles }),
    hasAnyRole: (wanted: readonly Role[]) => wanted.length === 0 || wanted.some((r) => roles.includes(r)),
  };
}

/** DialogService stand-in: `open` answers with the value registered for the dialog component. */
export function fakeDialogs() {
  const answers = new Map<unknown, unknown>();
  const service = {
    answers,
    open: jasmine.createSpy('open').and.callFake((component: unknown) => ({ closed: of(answers.get(component)) }) as Partial<DialogRef<unknown>>),
    confirm: jasmine.createSpy('confirm').and.resolveTo(true),
  };
  return service;
}

export function memoryStorage(): Storage {
  const data = new Map<string, string>();
  return {
    get length() {
      return data.size;
    },
    clear: () => data.clear(),
    getItem: (k: string) => data.get(k) ?? null,
    key: (i: number) => [...data.keys()][i] ?? null,
    removeItem: (k: string) => void data.delete(k),
    setItem: (k: string, v: string) => void data.set(k, v),
  };
}

/** AI status fake: AI off unless features are given. */
export const fakeAi = (features: AiFeature[] = []) => fakeAiStatus(features);

/** A ReportApi whose reports have no drill-through targets (or the given ones). */
export function reportsWithoutTargets(targets: DrillThroughTarget[] = []) {
  const api = jasmine.createSpyObj<ReportApi>('ReportApi', ['drillThroughTargets', 'get', 'run']);
  api.drillThroughTargets.and.returnValue(of(targets));
  return api;
}
