import { defaultOptions, emptyWells } from '@shared/charts/visual-options';
import { ReportDraft, changeType, draftQuery, measureColumnChoices } from './report-draft';

function draft(patch: Partial<ReportDraft> = {}): ReportDraft {
  return {
    name: 'R',
    description: null,
    workspaceId: 1,
    datasetId: 2,
    type: 'MATRIX',
    options: {
      ...defaultOptions(),
      wells: {
        ...emptyWells(),
        category: [{ field: 'region', timeGrain: null }],
        series: [{ field: 'day', timeGrain: 'YEAR' }],
        values: [
          { field: 'amount', aggregation: 'AVG' },
          { field: null, aggregation: 'COUNT' },
        ],
      },
    },
    filters: [],
    sort: [],
    limit: null,
    ...patch,
  };
}

describe('report draft: matrix and table totals', () => {
  it('asks the server for the matrix totals, rows then columns as dimensions', () => {
    const q = draftQuery(draft(), []);
    expect(q.dimensions.map((d) => d.field)).toEqual(['region', 'day']);
    expect(q.totals).toEqual({ groupings: [[], ['day__year'], ['region']] });
    const noGrand = draftQuery(draft({ options: { ...draft().options, matrix: { rowSubtotals: true, columnTotals: true, grandTotal: false } } }), []);
    expect(noGrand.totals).toEqual({ groupings: [['region']] });
  });

  it('asks for a table grand total only with the total row on', () => {
    const table = changeType(draft(), 'TABLE');
    expect(draftQuery(table, []).totals).toBeUndefined();
    expect(draftQuery({ ...table, options: { ...table.options, table: { totals: true } } }, []).totals).toEqual({ groupings: [[]] });
    expect(draftQuery(changeType(draft(), 'COLUMN'), []).totals).toBeUndefined();
  });

  it('lists the measure columns for conditional formatting', () => {
    expect(measureColumnChoices(draft(), (i) => i.field ?? 'Row count')).toEqual([
      { value: 'amount__avg', label: 'amount' },
      { value: 'row_count', label: 'Row count' },
    ]);
  });
});
