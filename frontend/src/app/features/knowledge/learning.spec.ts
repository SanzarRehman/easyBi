import { ExampleAnswer } from '@core/api/knowledge-models';
import { QueryDefinition } from '@core/api/models';
import { reasonLabel } from '@shared/ai/feedback-reasons';
import { answerSource, parseQuery, querySummary, queryText } from './learning';

const query = {
  datasetId: 4,
  dimensions: [{ field: 'status' }],
  measures: [{ field: 'amount', aggregation: 'SUM' }, { field: 'net' }],
  filters: [{ field: 'year', operator: 'EQ', values: [2023] }],
  sort: [],
} as unknown as QueryDefinition;

function answer(patch: Partial<ExampleAnswer> = {}): ExampleAnswer {
  return { datasetId: 4, datasetName: 'Orders', proposedDataset: null, query, title: 'T', explanation: null, ...patch };
}

describe('learning helpers', () => {
  it('names where an answer reads', () => {
    expect(answerSource(answer())).toBe('Orders');
    expect(answerSource(answer({ datasetName: null }))).toBe('Dataset #4');
    expect(answerSource(answer({ datasetId: null }))).toBe('Proposed dataset');
    const proposed = { workspaceId: 1, name: 'x', description: null, tables: [{ alias: 'a', tableId: 1 }, { alias: 'b', tableId: 2 }], fields: null } as never;
    expect(answerSource(answer({ datasetId: null, proposedDataset: proposed }))).toBe('Proposed dataset of 2 tables');
    expect(answerSource(answer({ datasetId: null, proposedDataset: proposed }), ['sales.orders'])).toBe('Proposed: sales.orders + 1 more');
    expect(answerSource(answer({ datasetId: null }), ['sales.orders'])).toBe('Proposed: sales.orders');
  });

  it('edits the query as JSON without its dataset', () => {
    const text = queryText(query);
    expect(text).not.toContain('datasetId');
    expect(queryText(null)).toBe('{}');
    expect(parseQuery(text)).toEqual({ query: JSON.parse(text) });
    expect(parseQuery('[1]')).toEqual({ error: 'The query must be a JSON object.' });
    expect(parseQuery('{oops')).toEqual({ error: 'The query is not valid JSON.' });
  });

  it('summarises a query and labels reasons', () => {
    expect(querySummary(query)).toBe('status, amount (SUM), net · 1 filter');
    expect(querySummary({ ...query, filters: [{}, {}] } as never)).toContain('2 filters');
    expect(querySummary({ dimensions: [], measures: [], filters: [] } as never)).toBe('');
    expect(querySummary(null)).toBe('');
    expect(reasonLabel('WRONG_JOIN')).toBe('Tables joined the wrong way');
    expect(reasonLabel(null)).toBeNull();
    expect(reasonLabel('NEW' as never)).toBe('NEW');
  });
});
