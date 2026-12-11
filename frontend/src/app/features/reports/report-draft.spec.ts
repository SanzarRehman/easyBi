import { DatasetField, Report, ResultColumn } from '@core/api/models';
import { defaultOptions, emptyWells } from '@shared/charts/visual-options';
import { wellItemFor } from '@shared/query/query-builder';
import {
  ReportDraft,
  addToWell,
  canAdminReport,
  canEditReport,
  changeType,
  csvFileName,
  draftFromReport,
  draftQuery,
  invalidItems,
  moveBetweenWells,
  moveWithinWell,
  newDraft,
  pruneSort,
  removeFromWell,
  resultToCsv,
  signature,
  sortChoices,
  toRequest,
  updateWellItem,
} from './report-draft';

function field(name: string, patch: Partial<DatasetField> = {}): DatasetField {
  return {
    name,
    tableAlias: 't',
    column: name,
    label: name[0].toUpperCase() + name.slice(1),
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

const region = field('region');
const amount = field('amount', { role: 'MEASURE', aggregation: 'SUM', dataType: 'NUMBER', format: 'NUMBER' });
const created = field('created', { dataType: 'DATE', format: 'DATE' });
const FIELDS = [region, amount, created];

function draft(patch: Partial<ReportDraft> = {}): ReportDraft {
  return { ...newDraft({ id: 3, workspaceId: 9, name: 'Sales' }), ...patch };
}

describe('report draft', () => {
  it('starts a new report on a dataset', () => {
    const d = newDraft({ id: 3, workspaceId: 9, name: 'Sales' });
    expect(d).toEqual(jasmine.objectContaining({ name: 'Sales report', datasetId: 3, workspaceId: 9, type: 'COLUMN', limit: null }));
    expect(d.options).toEqual(defaultOptions());
  });

  it('loads a saved version, deriving wells from the query when options have none', () => {
    const report = {
      workspaceId: 9,
      version: {
        id: 1,
        versionNo: 2,
        name: 'R',
        description: 'd',
        datasetId: 3,
        visual: { type: 'LINE', options: { v: 1, dataLabels: true } },
        query: { datasetId: 3, dimensions: [{ field: 'created', timeGrain: 'MONTH' }], measures: [{ field: 'amount', aggregation: 'SUM' }], filters: [{ field: 'region', operator: 'IN', values: ['N'] }], sort: [{ field: 'created__month', direction: 'ASC' }], limit: 100 },
        note: null,
        createdBy: 'a',
        createdAt: '',
        published: false,
      },
    } as unknown as Report;
    const d = draftFromReport(report);
    expect(d.type).toBe('LINE');
    expect(d.options.dataLabels).toBeTrue();
    expect(d.options.wells.category).toEqual([{ field: 'created', aggregation: null, timeGrain: 'MONTH' }]);
    expect(d.filters).toEqual([{ field: 'region', operator: 'IN', values: ['N'] }]);
    expect(d.limit).toBe(100);
    const withWells = draftFromReport({ ...report, version: { ...report.version, visual: { type: 'BAR', options: { wells: { values: [{ field: null, aggregation: 'COUNT' }] } } } } } as Report);
    expect(withWells.options.wells.values).toEqual([{ field: null, aggregation: 'COUNT', timeGrain: null }]);
    expect(withWells.options.wells.category).toEqual([]);
  });

  it('builds the query and the save request (versioned options, incomplete filters left out)', () => {
    let d = addToWell(draft(), 'category', wellItemFor(region, 'dimension', 'COLUMN'));
    d = addToWell(d, 'values', wellItemFor(amount, 'measure', 'COLUMN'));
    d = { ...d, filters: [{ field: 'region', operator: 'IN', values: ['N'] }, { field: 'amount', operator: 'BETWEEN', values: [1] }] };
    const q = draftQuery(d, FIELDS);
    expect(q.dimensions).toEqual([{ field: 'region', timeGrain: null }]);
    expect(q.measures).toEqual([{ field: 'amount', aggregation: 'SUM' }]);
    expect(q.filters.length).toBe(1);
    const req = toRequest({ ...d, name: '  Sales  ', description: '  ' }, FIELDS, ' first ');
    expect(req.name).toBe('Sales');
    expect(req.description).toBeNull();
    expect(req.note).toBe('first');
    expect(req.visual.type).toBe('COLUMN');
    expect(req.visual.options['v']).toBe(1);
    expect(toRequest(d, FIELDS, null).note).toBeNull();
  });

  it('adds to wells, replacing the item of a full single well and refusing full multi wells', () => {
    let d = addToWell(draft(), 'category', { field: 'region' });
    d = addToWell(d, 'category', { field: 'created', timeGrain: 'MONTH' });
    expect(d.options.wells.category.map((i) => i.field)).toEqual(['created']);
    let pie = draft({ type: 'SCATTER' });
    pie = addToWell(pie, 'values', { field: 'amount' });
    pie = addToWell(pie, 'values', { field: null, aggregation: 'COUNT' }, 0);
    expect(pie.options.wells.values.map((i) => i.field)).toEqual([null, 'amount']);
    expect(addToWell(pie, 'values', { field: 'x' })).toBe(pie);
    expect(addToWell(draft({ type: 'KPI' }), 'category', { field: 'x' }).options.wells.category).toEqual([]);
  });

  it('removes, reorders, updates and moves well items', () => {
    let d = draft({ type: 'TABLE' });
    d = addToWell(d, 'category', { field: 'region' });
    d = addToWell(d, 'category', { field: 'created' });
    d = moveWithinWell(d, 'category', 0, 1);
    expect(d.options.wells.category.map((i) => i.field)).toEqual(['created', 'region']);
    expect(moveWithinWell(d, 'category', 0, 5)).toBe(d);
    d = updateWellItem(d, 'category', 0, { timeGrain: 'YEAR' });
    expect(d.options.wells.category[0].timeGrain).toBe('YEAR');
    d = moveBetweenWells(d, 'category', 1, 'values', 0, (i) => ({ ...i, aggregation: 'COUNT_DISTINCT' }));
    expect(d.options.wells.values).toEqual([{ field: 'region', aggregation: 'COUNT_DISTINCT' }]);
    expect(d.options.wells.category.length).toBe(1);
    expect(moveBetweenWells(d, 'category', 9, 'values', 0, (i) => i)).toBe(d);
    d = removeFromWell(d, 'values', 0);
    expect(d.options.wells.values).toEqual([]);
  });

  it('keeps the draft unchanged when a move target is full', () => {
    let d = draft({ type: 'KPI' });
    d = addToWell(d, 'values', { field: 'amount', aggregation: 'SUM' });
    const pie = changeType(addToWell(addToWell(draft(), 'category', { field: 'region' }), 'values', { field: 'amount' }), 'SCATTER');
    expect(moveBetweenWells(pie, 'category', 0, 'values', 0, (i) => i).options.wells.values.length).toBe(2);
    expect(changeType(d, 'KPI')).toBe(d);
  });

  it('changes the visual type, adapting wells', () => {
    let d = addToWell(draft({ type: 'TABLE' }), 'category', { field: 'region' });
    d = addToWell(d, 'category', { field: 'created' });
    const bar = changeType(d, 'BAR');
    expect(bar.type).toBe('BAR');
    expect(bar.options.wells.category.length).toBe(1);
  });

  it('offers sort choices and prunes sorts on removed columns', () => {
    let d = addToWell(draft(), 'category', { field: 'created', timeGrain: 'MONTH' });
    d = addToWell(d, 'values', { field: 'amount', aggregation: 'SUM' });
    const choices = sortChoices(d, (i, k) => `${k}:${i.field}`);
    expect(choices).toEqual([
      { value: 'created__month', label: 'dimension:created' },
      { value: 'amount__sum', label: 'measure:amount' },
    ]);
    d = { ...d, sort: [{ field: 'amount__sum', direction: 'DESC' }, { field: 'gone', direction: 'ASC' }] };
    expect(pruneSort(d).sort).toEqual([{ field: 'amount__sum', direction: 'DESC' }]);
    const removed = removeFromWell(d, 'values', 0);
    expect(removed.sort).toEqual([]);
    expect(pruneSort(draft())).toEqual(draft());
  });

  it('flags well items the dataset no longer allows', () => {
    let d = draft({ type: 'TABLE' });
    d = addToWell(d, 'category', { field: 'gone' });
    d = addToWell(d, 'category', { field: 'region', timeGrain: 'MONTH' });
    d = addToWell(d, 'values', { field: 'region', aggregation: 'SUM' });
    d = addToWell(d, 'values', { field: null, aggregation: 'COUNT' });
    expect(invalidItems(d, FIELDS)).toEqual(["Field 'gone' is not available", 'Region cannot be grouped by month', 'Region cannot use sum']);
    expect(invalidItems(draft(), FIELDS)).toEqual([]);
  });

  it('tracks changes by signature', () => {
    expect(signature(draft())).toBe(signature(draft()));
    expect(signature(draft({ name: 'x' }))).not.toBe(signature(draft()));
  });

  it('decides who edits and administers reports', () => {
    expect(canEditReport('CONTRIBUTOR', [])).toBeTrue();
    expect(canEditReport('VIEWER', [])).toBeFalse();
    expect(canEditReport(null, ['PLATFORM_ADMIN'])).toBeTrue();
    expect(canAdminReport('CONTRIBUTOR', [])).toBeFalse();
    expect(canAdminReport('ADMIN', [])).toBeTrue();
  });

  it('exports results as CSV with quoting and formula neutralising', () => {
    const cols: ResultColumn[] = [
      { name: 'r', label: 'Region, name', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: 'r', aggregation: null, timeGrain: null },
      { name: 'd', label: 'Day', role: 'DIMENSION', dataType: 'DATE', format: 'DATE', masked: false, field: 'd', aggregation: null, timeGrain: 'DAY' },
      { name: 'n', label: 'N', role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: 'n', aggregation: 'SUM', timeGrain: null },
    ];
    const csv = resultToCsv({ columns: cols, rows: [['Say "hi"', '2026-01-02', 1234.5], ['=cmd()', null, -3]] });
    expect(csv).toBe('"Region, name",Day,N\r\n"Say ""hi""",2026-01-02,1234.5\r\n\'=cmd(),,-3\r\n');
    expect(csvFileName('Sales by Region!')).toBe('sales-by-region.csv');
    expect(csvFileName('***')).toBe('report.csv');
  });
});
