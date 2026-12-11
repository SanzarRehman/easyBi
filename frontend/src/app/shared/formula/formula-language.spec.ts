import {
  FORMULA_FUNCTIONS,
  applyCompletion,
  completionContext,
  enclosingCall,
  errorSegments,
  inString,
  lineColumn,
  matchFields,
  matchFunctions,
  nameFromLabel,
  stringMask,
  uniqueName,
} from './formula-language';

const FIELDS = [
  { name: 'revenue', label: 'Revenue', dataType: 'NUMBER' as const },
  { name: 'cost', label: 'Cost of goods', dataType: 'NUMBER' as const },
  { name: 'order_date', label: 'Order date', dataType: 'DATE' as const },
  { name: 'margin', label: 'Margin', dataType: 'NUMBER' as const, calculated: true },
];

describe('formula language', () => {
  describe('text literals', () => {
    it('knows when the caret is inside quotes, with doubled quotes escaped', () => {
      const text = "IF([a] = 'it''s [x', 1, 2)";
      expect(inString(text, 10)).toBeTrue();
      expect(inString(text, 14)).toBeTrue();
      expect(inString(text, 21)).toBeFalse();
      expect(inString('[a]', 2)).toBeFalse();
    });

    it('masks every offset inside a literal', () => {
      const mask = stringMask("a'b''c'd");
      expect(mask.slice(0, 8)).toEqual([false, true, true, true, true, true, true, false]);
      expect(stringMask("'open")[5]).toBeTrue();
    });
  });

  describe('completion context', () => {
    it('suggests fields after an unclosed [', () => {
      expect(completionContext('SUM([rev', 8)).toEqual({ kind: 'field', start: 4, end: 8, query: 'rev', closed: false });
    });

    it('replaces through the closing bracket when the caret is inside one', () => {
      expect(completionContext('[rev] + 1', 2)).toEqual({ kind: 'field', start: 0, end: 5, query: 'r', closed: true });
    });

    it('suggests functions while typing a word, never after a number or in text', () => {
      expect(completionContext('ROU', 3)).toEqual({ kind: 'function', start: 0, end: 3, query: 'ROU' });
      expect(completionContext('1 + co', 6)).toEqual({ kind: 'function', start: 4, end: 6, query: 'co' });
      expect(completionContext('12e', 3)).toBeNull();
      expect(completionContext("'su", 3)).toBeNull();
      expect(completionContext('[a] + ', 6)).toBeNull();
      expect(completionContext("'[x", 3)).toBeNull();
    });

    it('stops looking for [ at a ] or a line break', () => {
      expect(completionContext('[a] b', 5)?.kind).toBe('function');
      expect(completionContext('[a\nb', 4)?.kind).toBe('function');
    });
  });

  describe('matching', () => {
    it('matches fields by name or label, prefix matches first', () => {
      expect(matchFields(FIELDS, 'co').map((f) => f.name)).toEqual(['cost']);
      expect(matchFields(FIELDS, 'date').map((f) => f.name)).toEqual(['order_date']);
      expect(matchFields(FIELDS, 'r').map((f) => f.name)).toEqual(['revenue', 'order_date', 'margin']);
      expect(matchFields(FIELDS, '').length).toBe(4);
      expect(matchFields(FIELDS, '', 2).length).toBe(2);
    });

    it('matches functions by prefix, case-insensitive', () => {
      expect(matchFunctions('cou').map((f) => f.name)).toEqual(['COUNT', 'COUNT_DISTINCT']);
      expect(matchFunctions('')).toEqual([]);
      expect(FORMULA_FUNCTIONS.find((f) => f.name === 'SUM')?.aggregate).toBeTrue();
    });
  });

  describe('applying a suggestion', () => {
    it('inserts a field as [name] and puts the caret after it', () => {
      const ctx = completionContext('SUM([rev', 8)!;
      expect(applyCompletion('SUM([rev', ctx, 'revenue')).toEqual({ text: 'SUM([revenue]', caret: 13 });
    });

    it('replaces an existing bracketed name', () => {
      const ctx = completionContext('[rev] + 1', 2)!;
      expect(applyCompletion('[rev] + 1', ctx, 'revenue')).toEqual({ text: '[revenue] + 1', caret: 9 });
    });

    it('inserts a function with its parenthesis', () => {
      const ctx = completionContext('ro', 2)!;
      expect(applyCompletion('ro', ctx, 'ROUND')).toEqual({ text: 'ROUND(', caret: 6 });
      expect(applyCompletion('tod', completionContext('tod', 3)!, 'TODAY')).toEqual({ text: 'TODAY()', caret: 7 });
    });

    it('reuses a parenthesis that is already there', () => {
      const ctx = completionContext('ro([a])', 1)!;
      expect(applyCompletion('ro([a])', ctx, 'ROUND')).toEqual({ text: 'ROUND([a])', caret: 6 });
    });
  });

  describe('signature help', () => {
    it('finds the innermost call around the caret', () => {
      expect(enclosingCall('ROUND(SUM([a]), ', 16)?.name).toBe('ROUND');
      expect(enclosingCall('ROUND(SUM([a]', 13)?.name).toBe('SUM');
      expect(enclosingCall('ROUND (1', 8)?.name).toBe('ROUND');
    });

    it('ignores parentheses in text and unknown or missing calls', () => {
      expect(enclosingCall("IF([a] = '(', ", 14)?.name).toBe('IF');
      expect(enclosingCall('FOO(1', 5)).toBeNull();
      expect(enclosingCall('(1 + 2', 6)).toBeNull();
      expect(enclosingCall('[a] + 1', 7)).toBeNull();
    });
  });

  describe('error spans', () => {
    const at = (position: number | null, length: number | null) => [{ message: 'Bad', position, length }];

    it('splits the text around the error span', () => {
      expect(errorSegments('SUM([nope])', at(4, 6))).toEqual([
        { text: 'SUM(', error: null },
        { text: '[nope]', error: 'Bad' },
        { text: ')', error: null },
      ]);
    });

    it('marks one character for an empty span and the last one past the end', () => {
      expect(errorSegments('1 +', at(3, 0))).toEqual([
        { text: '1 ', error: null },
        { text: '+', error: 'Bad' },
      ]);
      expect(errorSegments('ab', at(0, null))).toEqual([
        { text: 'a', error: 'Bad' },
        { text: 'b', error: null },
      ]);
    });

    it('leaves the text alone without a positioned error', () => {
      expect(errorSegments('abc', at(null, null))).toEqual([{ text: 'abc', error: null }]);
      expect(errorSegments('', at(0, 1))).toEqual([{ text: '', error: null }]);
      expect(errorSegments('abc', [])).toEqual([{ text: 'abc', error: null }]);
    });
  });

  it('turns an offset into line and column', () => {
    expect(lineColumn('ab\ncd', 4)).toEqual({ line: 2, column: 2 });
    expect(lineColumn('abc', 0)).toEqual({ line: 1, column: 1 });
  });

  it('derives field names from labels', () => {
    expect(nameFromLabel('Profit margin %')).toBe('profit_margin');
    expect(nameFromLabel('2024 sales')).toBe('f_2024_sales');
    expect(nameFromLabel('!!!')).toBe('');
    expect(uniqueName('margin', new Set(['margin', 'margin_2']))).toBe('margin_3');
    expect(uniqueName('free', new Set())).toBe('free');
  });
});
