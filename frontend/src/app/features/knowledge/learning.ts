import { ExampleAnswer } from '@core/api/knowledge-models';
import { QueryDefinition } from '@core/api/models';

/** "Orders" for an answer on a dataset; "Proposed: sales.orders + 2 more" for a proposed one. */
export function answerSource(a: ExampleAnswer, tables: string[] = []): string {
  if (a.datasetId) return a.datasetName ?? `Dataset #${a.datasetId}`;
  const count = a.proposedDataset?.tables?.length ?? tables.length;
  const first = tables[0];
  if (!count) return 'Proposed dataset';
  if (!first) return `Proposed dataset of ${count} ${count === 1 ? 'table' : 'tables'}`;
  return count > 1 ? `Proposed: ${first} + ${count - 1} more` : `Proposed: ${first}`;
}

/** The query as editable JSON, without its dataset id (the answer's dataset is kept). */
export function queryText(query: QueryDefinition | null | undefined): string {
  if (!query) return '{}';
  const { datasetId: _ignored, ...rest } = query as QueryDefinition & { datasetId?: number | null };
  return JSON.stringify(rest, null, 2);
}

/** The edited query, or why it is not one. */
export function parseQuery(text: string): { query: QueryDefinition } | { error: string } {
  try {
    const value: unknown = JSON.parse(text);
    if (!value || typeof value !== 'object' || Array.isArray(value)) return { error: 'The query must be a JSON object.' };
    return { query: value as QueryDefinition };
  } catch {
    return { error: 'The query is not valid JSON.' };
  }
}

/** "status, total_amount (SUM) · 1 filter" for a query, to recognise it in a list. */
export function querySummary(q: QueryDefinition | null | undefined): string {
  if (!q) return '';
  const parts: string[] = [];
  const dims = (q.dimensions ?? []).map((d) => d.field);
  const measures = (q.measures ?? []).map((m) => (m.aggregation ? `${m.field} (${m.aggregation})` : m.field));
  const fields = [...dims, ...measures].filter(Boolean);
  if (fields.length) parts.push(fields.join(', '));
  const filters = q.filters?.length ?? 0;
  if (filters) parts.push(`${filters} ${filters === 1 ? 'filter' : 'filters'}`);
  return parts.join(' · ');
}
