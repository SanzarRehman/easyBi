// Test data and fakes for the report specs (imported by specs only).
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { AiFeature } from '@core/api/models';
import { DialogRef } from '@angular/cdk/dialog';
import { signal } from '@angular/core';
import { Dataset, DatasetField, QueryResult, Report, ReportListItem, Role } from '@core/api/models';
import { Observable, of } from 'rxjs';
import { provideEchartsCore } from 'ngx-echarts';

/** ECharts for specs that render charts (lazy, like the app). */
export const ECHARTS = provideEchartsCore({ echarts: () => import('echarts') });

export function field(name: string, label: string, patch: Partial<DatasetField> = {}): DatasetField {
  return {
    name,
    tableAlias: 'task',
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

export const FIELDS: DatasetField[] = [
  field('proc_name', 'Process'),
  field('created', 'Created', { dataType: 'TIMESTAMP', format: 'DATE' }),
  field('priority', 'Priority', { role: 'MEASURE', aggregation: 'SUM', dataType: 'NUMBER', format: 'NUMBER' }),
  field('owner', 'Owner', { access: 'MASKED' }),
  field('salary', 'Salary', { access: 'HIDDEN', dataType: 'NUMBER' }),
];

export function dataset(patch: Partial<Dataset> = {}): Dataset {
  return {
    id: 2,
    workspaceId: 5,
    name: 'Tasks',
    description: null,
    status: 'PUBLISHED',
    revision: 1,
    myRole: 'ADMIN',
    tables: [{ alias: 'task', tableId: 94, schema: 's', table: 'act_ru_task', active: true, parentAlias: null, joinType: null, cardinality: null, relationship: null, constraintName: null, joinColumns: [] }],
    fields: FIELDS,
    warnings: [],
    createdBy: 'a',
    createdAt: '',
    updatedBy: 'a',
    updatedAt: '',
    publishedBy: null,
    publishedAt: null,
    ...patch,
  };
}

export const RESULT: QueryResult = {
  datasetId: 2,
  columns: [
    { name: 'proc_name', label: 'Process', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: 'proc_name', aggregation: null, timeGrain: null },
    { name: 'row_count', label: 'Row Count', role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: null, aggregation: 'COUNT', timeGrain: null },
  ],
  rows: [
    ['Alpha', 3],
    ['Beta', 5],
  ],
  rowCount: 2,
  truncated: false,
  warnings: [],
  appliedSecurity: { rowFilters: [], maskedFields: [], noRows: false, noRowsReason: null },
  sql: 'select 1',
  elapsedMillis: 7,
  executedAt: '2026-12-11T00:00:00Z',
};

export function report(patch: Partial<Report> = {}): Report {
  return {
    id: 7,
    workspaceId: 5,
    myRole: 'ADMIN',
    version: {
      id: 70,
      versionNo: 2,
      name: 'Tasks by process',
      description: 'How busy',
      datasetId: 2,
      visual: {
        type: 'COLUMN',
        options: { v: 1, wells: { category: [{ field: 'proc_name' }], values: [{ field: null, aggregation: 'COUNT' }] } },
      },
      query: {
        datasetId: 2,
        dimensions: [{ field: 'proc_name', timeGrain: null }],
        measures: [{ field: null, aggregation: 'COUNT' }],
        filters: [{ field: 'proc_name', operator: 'IN', values: ['Alpha', 'Beta'] }],
        sort: [],
        limit: 100,
      },
      note: null,
      createdBy: 'a',
      createdAt: '2026-12-10T00:00:00Z',
      published: false,
    },
    latestVersionNo: 2,
    publishedVersionNo: 1,
    createdBy: 'a',
    createdAt: '2026-12-10T00:00:00Z',
    updatedBy: 'a',
    updatedAt: '2026-12-10T00:00:00Z',
    publishedBy: 'a',
    publishedAt: '2026-12-10T00:00:00Z',
    ...patch,
  };
}

/** A saved report that uses a report formula, "Show value as", Totals and Top N with Others. */
export function analyticReport(): Report {
  const r = report();
  return {
    ...r,
    version: {
      ...r.version,
      visual: {
        type: 'COLUMN',
        options: {
          v: 1,
          wells: {
            category: [{ field: 'proc_name' }],
            values: [{ field: 'priority', aggregation: 'SUM', modifier: { type: 'PERCENT_OF_TOTAL' } }, { field: 'band_count', aggregation: null }],
          },
        },
      },
      query: {
        datasetId: 2,
        dimensions: [{ field: 'proc_name', timeGrain: null }],
        measures: [
          { field: 'priority', aggregation: 'SUM', modifier: { type: 'PERCENT_OF_TOTAL' } },
          { field: 'band_count', aggregation: null },
        ],
        filters: [],
        sort: [{ field: 'priority__sum__percent_of_total', direction: 'DESC' }],
        limit: 100,
        calculatedFields: [{ name: 'band_count', expression: 'COUNT()', label: 'Bands', format: null }],
        having: [{ field: 'priority__sum__percent_of_total', aggregation: null, operator: 'GT', values: [0.1] }],
        topN: { field: 'priority__sum__percent_of_total', aggregation: null, n: 5, direction: 'TOP', partitionBy: [], others: true },
      },
    },
  };
}

export function listItem(patch: Partial<ReportListItem> = {}): ReportListItem {
  return {
    id: 7,
    workspaceId: 5,
    workspaceName: 'Ops',
    name: 'Tasks by process',
    description: 'How busy',
    datasetId: 2,
    visualType: 'COLUMN',
    latestVersionNo: 2,
    publishedVersionNo: 1,
    unpublishedChanges: true,
    createdBy: 'a',
    createdAt: '2026-12-10T00:00:00Z',
    updatedBy: 'a',
    updatedAt: '2026-12-10T00:00:00Z',
    publishedAt: null,
    ...patch,
  };
}

export function fakeAuth(roles: Role[]) {
  return {
    roles: signal(roles),
    user: signal({ id: 1, username: 'u', displayName: 'U', roles }),
    hasAnyRole: (wanted: readonly Role[]) => wanted.length === 0 || wanted.some((r) => roles.includes(r)),
  };
}

/** DialogService fake: `answers.set(Component, value)` decides what a dialog closes with. */
export function fakeDialogs() {
  const answers = new Map<unknown, unknown>();
  return {
    answers,
    open: jasmine.createSpy('open').and.callFake((component: unknown) => ({ closed: of(answers.get(component)) }) as Partial<DialogRef<unknown>>),
    confirm: jasmine.createSpy('confirm').and.resolveTo(true),
  };
}

/** AI status fake: AI off unless features are given. */
export const fakeAi = (features: AiFeature[] = []) => fakeAiStatus(features);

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
