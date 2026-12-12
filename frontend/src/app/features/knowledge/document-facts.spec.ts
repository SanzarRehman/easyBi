import {
  appliedLink,
  documentKindLabel,
  factFields,
  factRows,
  factTitle,
  formatBytes,
  fromForm,
  highlight,
  readLabel,
  readPercent,
  toForm,
} from './document-facts';
import { documentFact, knowledgeDocument } from './knowledge-fixtures';

describe('document facts', () => {
  it('labels documents and their reading', () => {
    expect(documentKindLabel('CR')).toBe('Change request');
    expect(documentKindLabel('X' as never)).toBe('X');
    expect(readLabel(knowledgeDocument({ readStatus: 'NEW' }))).toBe('Not read yet');
    expect(readLabel(knowledgeDocument({ readStatus: 'RUNNING', readChunks: 1 }))).toBe('Reading: 1 of 2 parts');
    expect(readLabel(knowledgeDocument({ readStatus: 'FAILED' }))).toBe('Reading failed');
    expect(readLabel(knowledgeDocument({ pending: 1 }))).toBe('1 fact to review');
    expect(readLabel(knowledgeDocument({ pending: 3 }))).toBe('3 facts to review');
    expect(readLabel(knowledgeDocument({ pending: 0 }))).toBe('Reviewed');
    expect(readPercent(knowledgeDocument({ readChunks: 1 }))).toBe(50);
    expect(readPercent(knowledgeDocument({ chunks: 0 }))).toBe(0);
    expect(formatBytes(512)).toBe('512 B');
    expect(formatBytes(20480)).toBe('20 KB');
    expect(formatBytes(3 * 1024 * 1024)).toBe('3.0 MB');
  });

  it('titles and describes every kind of fact', () => {
    expect(factTitle(documentFact())).toBe('Invoice');
    expect(factTitle(documentFact({ kind: 'TABLE', payload: { table: 'invoice' } }))).toBe('invoice');
    expect(factTitle(documentFact({ kind: 'COLUMN', payload: { table: 'invoice', column: 'status' } }))).toBe('invoice.status');
    expect(factTitle(documentFact({ kind: 'JOIN', payload: { fromTable: 'a', fromColumns: ['x'], toTable: 'b', toColumns: ['id'] } }))).toBe('a.x → b.id');
    expect(factTitle(documentFact({ kind: 'CHANGE', payload: { action: 'ADD', summary: 'Refunds' } }))).toBe('ADD: Refunds');

    expect(factRows(documentFact()).map((r) => r.label)).toEqual(['Definition', 'Synonyms']);
    const metric = factRows(documentFact({ kind: 'METRIC', payload: { name: 'R', table: 't', expression: 'SUM([a])', unit: 'USD', definition: 7 } }));
    expect(metric.map((r) => r.label)).toEqual(['Definition', 'Table', 'Formula', 'Unit']);
    expect(metric[0].value).toBe('7');
    const column = factRows(documentFact({ kind: 'COLUMN', current: 'Old', payload: { description: 'New', values: [{ value: 'P', meaning: 'paid' }, null] } }));
    expect(column).toEqual([
      { label: 'Proposed', value: 'New', mono: false },
      { label: 'Now', value: 'Old', mono: false },
      { label: 'Codes', value: 'P = paid', mono: false },
    ]);
    expect(factRows(documentFact({ kind: 'JOIN', payload: {} }))).toEqual([]);
    expect(factRows(documentFact({ kind: 'CHANGE', payload: { tables: ['a', 'b'] } }))[0].value).toBe('a, b');
    expect(factRows(documentFact({ kind: 'TERM', payload: { synonyms: 'not a list' } }))).toEqual([]);
  });

  it('turns payloads into form text and back', () => {
    expect(factFields('JOIN').map((f) => f.key)).toEqual(['fromTable', 'fromColumns', 'toTable', 'toColumns']);
    const column = { table: 'invoice', column: 'status', description: 'State', values: [{ value: 'P', meaning: 'paid = settled' }] };
    const form = toForm('COLUMN', column);
    expect(form['values']).toBe('P = paid = settled');
    expect(fromForm('COLUMN', { ...form, values: form['values'] + '\nO = open\nbroken\n = x' })).toEqual({
      ...column,
      values: [
        { value: 'P', meaning: 'paid = settled' },
        { value: 'O', meaning: 'open' },
      ],
    });
    const term = toForm('TERM', { name: 'Invoice', definition: 'Bill', synonyms: ['Bill', 'Statement'] });
    expect(term['synonyms']).toBe('Bill, Statement');
    expect(fromForm('TERM', { ...term, definition: '  ', synonyms: 'A, , B' })).toEqual({ name: 'Invoice', synonyms: ['A', 'B'] });
  });

  it('highlights the quote in its excerpt and links what was applied', () => {
    expect(highlight('One. An Invoice is a bill. Two.', 'an invoice')).toEqual({ before: 'One. ', match: 'An Invoice', after: ' is a bill. Two.' });
    expect(highlight('text', 'missing')).toEqual({ before: 'text', match: '', after: '' });
    expect(highlight('text', '')).toEqual({ before: 'text', match: '', after: '' });
    expect(appliedLink('term:12')).toEqual({ label: 'Open the term', path: ['/glossary/terms', 12] });
    expect(appliedLink('table:5')!.path).toEqual(['/catalog/tables', 5]);
    expect(appliedLink('relationship:40')!.path).toEqual(['/catalog/relationships']);
    expect(appliedLink('column:7')).toBeNull();
    expect(appliedLink(null)).toBeNull();
    expect(appliedLink('term:x')).toBeNull();
  });
});
