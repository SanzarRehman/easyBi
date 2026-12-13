import { AskResponse } from '@core/api/models';
import { VisualOptions } from '../charts/visual-options';
import { AI_REPORT_NOTE, askSort, askToDraft, askVisual, askVisualType, askWells, draftQueryOf, draftToRequest, withCreatedDataset } from './ask-draft';

function answer(patch: Partial<AskResponse> = {}): AskResponse {
  return {
    datasetId: 2,
    datasetName: 'Tasks',
    proposedDataset: null,
    query: {
      datasetId: 2,
      dimensions: [{ field: 'created', timeGrain: 'MONTH' }],
      measures: [{ field: null, aggregation: 'COUNT' }],
      filters: [{ field: 'proc_name', operator: 'IN', values: ['A'] }],
      sort: [{ field: 'created', direction: 'ASC' }],
      limit: 100,
    },
    visual: { type: 'LINE', options: { legend: { position: 'top' }, wells: { category: [{ field: 'nonsense' }] } } },
    title: 'Tasks per month',
    explanation: 'Counts tasks by month of creation.',
    assumptions: ['Created means the task creation time'],
    warnings: [],
    result: null,
    repairRounds: 0,
    ...patch,
  };
}

describe('ask-draft', () => {
  it('accepts known visual types in any case and falls back to TABLE', () => {
    expect(askVisualType('bar')).toBe('BAR');
    expect(askVisualType(' COMBO ')).toBe('COMBO');
    expect(askVisualType('heatmap')).toBe('HEATMAP');
    expect(askVisualType('SANKEY')).toBe('TABLE');
    expect(askVisualType(null)).toBe('TABLE');
  });

  it('derives wells from the query, never from the model options', () => {
    const visual = askVisual(answer());
    const options = visual.options as unknown as VisualOptions;
    expect(visual.type).toBe('LINE');
    expect(options.v).toBe(1);
    expect(options.wells.category).toEqual([{ field: 'created', aggregation: null, timeGrain: 'MONTH' }]);
    expect(options.wells.values).toEqual([{ field: null, aggregation: 'COUNT', timeGrain: null }]);
    expect(options.legend.position).toBe('top'); // valid v1 parts are kept
    expect(options.title).toEqual({ show: true, text: null });
  });

  it('keeps the newer visual types when the query fits them', () => {
    const query = { dimensions: [{ field: 'a' }, { field: 'b' }], measures: [{ field: 'n', aggregation: 'SUM' as const }], filters: [], sort: [] };
    const heat = askWells('HEATMAP', query);
    expect(heat.type).toBe('HEATMAP');
    expect(heat.wells.category.map((w) => w.field)).toEqual(['a']);
    expect(heat.wells.series.map((w) => w.field)).toEqual(['b']);
    expect(askWells('FUNNEL', query).type).toBe('TABLE'); // a funnel has one stage dimension
  });

  it('puts a second dimension on the legend of series charts', () => {
    const { type, wells } = askWells('COLUMN', {
      dimensions: [{ field: 'a' }, { field: 'b' }],
      measures: [{ field: 'n', aggregation: 'SUM' }],
      filters: [],
      sort: [],
    });
    expect(type).toBe('COLUMN');
    expect(wells.category.map((w) => w.field)).toEqual(['a']);
    expect(wells.series.map((w) => w.field)).toEqual(['b']);
  });

  it('falls back to a table when the query does not fit the visual', () => {
    // three dimensions on a bar chart, two measures on a pie, a pie without a dimension, a scatter with one measure
    expect(askWells('BAR', { dimensions: [{ field: 'a' }, { field: 'b' }, { field: 'c' }], measures: [{ field: null, aggregation: 'COUNT' }], filters: [], sort: [] }).type).toBe('TABLE');
    expect(askWells('PIE', { dimensions: [{ field: 'a' }], measures: [{ field: 'x', aggregation: 'SUM' }, { field: 'y', aggregation: 'SUM' }], filters: [], sort: [] }).type).toBe('TABLE');
    expect(askWells('PIE', { dimensions: [], measures: [{ field: 'x', aggregation: 'SUM' }], filters: [], sort: [] }).type).toBe('TABLE');
    expect(askWells('SCATTER', { dimensions: [{ field: 'a' }], measures: [{ field: 'x', aggregation: 'SUM' }], filters: [], sort: [] }).type).toBe('TABLE');
    const kpi = askWells('KPI', { dimensions: [], measures: [{ field: null, aggregation: 'COUNT' }], filters: [], sort: [] });
    expect(kpi.type).toBe('KPI');
    const table = askWells('TABLE', null);
    expect(table.type).toBe('TABLE');
  });

  it('maps sorts to result column names and drops unknown fields', () => {
    expect(
      askSort({
        dimensions: [{ field: 'created', timeGrain: 'MONTH' }, { field: 'proc' }],
        measures: [{ field: 'amount', aggregation: 'SUM' }, { field: null, aggregation: 'COUNT' }],
        filters: [],
        sort: [
          { field: 'created', direction: 'DESC' },
          { field: 'amount' },
          { field: 'row_count', direction: 'DESC' },
          { field: 'proc' },
          { field: 'gone' },
          { field: 'created__month' },
        ],
      }),
    ).toEqual([
      { field: 'created__month', direction: 'DESC' },
      { field: 'amount__sum', direction: 'ASC' },
      { field: 'row_count', direction: 'DESC' },
      { field: 'proc', direction: 'ASC' },
    ]);
  });

  it('builds a designer draft and the matching report request', () => {
    const draft = askToDraft(answer(), 2, 5);
    expect(draft).toEqual(
      jasmine.objectContaining({ name: 'Tasks per month', workspaceId: 5, datasetId: 2, type: 'LINE', limit: 100, description: null }),
    );
    expect(draft.filters).toEqual([{ field: 'proc_name', operator: 'IN', values: ['A'] }]);
    expect(draft.sort).toEqual([{ field: 'created__month', direction: 'ASC' }]);

    const request = draftToRequest(draft, '  My report ');
    expect(request.name).toBe('My report');
    expect(request.note).toBe(AI_REPORT_NOTE);
    expect(request.visual.type).toBe('LINE');
    expect((request.visual.options as { v: number }).v).toBe(1);
    expect(request.query).toEqual({
      datasetId: 2,
      dimensions: [{ field: 'created', timeGrain: 'MONTH' }],
      measures: [{ field: null, aggregation: 'COUNT' }],
      filters: [{ field: 'proc_name', operator: 'IN', values: ['A'] }],
      sort: [{ field: 'created__month', direction: 'ASC' }],
      limit: 100,
    });
    expect(draftQueryOf({ ...draft, type: 'KPI' }).limit).toBe(1);
  });

  it('names untitled answers and caps long titles', () => {
    expect(askToDraft(answer({ title: null }), 2, 5).name).toBe('AI report');
    expect(askToDraft(answer({ title: 'x'.repeat(300) }), 2, 5).name.length).toBe(200);
  });

  it('points the answer at a created dataset and drops the "not run" warning', () => {
    const proposed = answer({
      datasetId: null,
      datasetName: null,
      proposedDataset: { workspaceId: 5, name: 'New', description: null, tables: [{ tableId: 9 }], fields: null },
      query: { dimensions: [], measures: [{ field: null, aggregation: 'COUNT' }], filters: [], sort: [] },
      warnings: ['The query was not run because the dataset does not exist yet', 'Other'],
    });
    const done = withCreatedDataset(proposed, 44, 'New');
    expect(done.datasetId).toBe(44);
    expect(done.datasetName).toBe('New');
    expect(done.proposedDataset).toBeNull();
    expect(done.query.datasetId).toBe(44);
    expect(done.warnings).toEqual(['Other']);
  });
});
