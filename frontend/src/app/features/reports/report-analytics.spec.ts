import { ApiFieldError, QueryHaving } from '@core/api/models';
import { emptyWells } from '@shared/charts/visual-options';
import {
  ROWS_CHOICE,
  activeTopN,
  completeHaving,
  dimensionChoices,
  hasPlacedErrors,
  havingProblem,
  measureChoices,
  noErrors,
  othersUnavailable,
  placeErrors,
  targetOf,
  targetValue,
  topNProblem,
} from './report-analytics';

function wells() {
  const w = emptyWells();
  w.category = [{ field: 'proc', timeGrain: null }];
  w.series = [{ field: 'created', timeGrain: 'MONTH' }];
  w.values = [{ field: 'prio', aggregation: 'SUM', modifier: { type: 'PERCENT_OF_TOTAL' } }];
  return w;
}

const label = (item: { field: string | null }) => item.field ?? 'rows';

function err(path: string | null, patch: Partial<ApiFieldError> = {}): ApiFieldError {
  return { code: 'X', message: `bad ${path}`, path, field: null, position: null, length: null, ...patch };
}

describe('report analytics', () => {
  const measures = measureChoices('COLUMN', wells(), label);
  const dimensions = dimensionChoices('COLUMN', wells(), label);

  it('offers the measure columns plus Row count, and the dimension columns', () => {
    expect(measures).toEqual([
      { value: 'prio__sum__percent_of_total', label: 'prio' },
      { value: ROWS_CHOICE, label: 'Row count' },
    ]);
    const w = wells();
    w.values = [{ field: null, aggregation: 'COUNT' }];
    expect(measureChoices('COLUMN', w, label)).toEqual([{ value: ROWS_CHOICE, label: 'rows' }]);
    expect(dimensions.map((d) => d.value)).toEqual(['proc', 'created__month']);
  });

  it('converts between choices and stored targets', () => {
    expect(targetOf(ROWS_CHOICE)).toEqual({ field: null, aggregation: 'COUNT' });
    expect(targetOf('a__sum')).toEqual({ field: 'a__sum', aggregation: null });
    expect(targetValue({ field: null })).toBe(ROWS_CHOICE);
  });

  it('leaves incomplete HAVING conditions out and sends numbers', () => {
    const h = (patch: Partial<QueryHaving>): QueryHaving => ({ field: 'prio__sum__percent_of_total', operator: 'GT', values: ['0.2'], ...patch });
    expect(havingProblem(h({}), measures)).toBeNull();
    expect(havingProblem(h({ field: 'gone__sum' }), measures)).toBe('Pick a value of the visual');
    expect(havingProblem(h({ values: [] }), measures)).toBe('Enter a number');
    expect(havingProblem(h({ values: ['abc'] }), measures)).toBe('Enter a number');
    expect(havingProblem(h({ operator: 'BETWEEN', values: ['1'] }), measures)).toBe('Enter two numbers');
    expect(havingProblem(h({ operator: 'IS_NULL', values: [] }), measures)).toBeNull();
    expect(completeHaving([h({}), h({ values: [] }), h({ operator: 'BETWEEN', values: ['1', '2', '3'] }), h({ field: null, aggregation: 'COUNT', values: ['5'] })], measures)).toEqual([
      { field: 'prio__sum__percent_of_total', aggregation: null, operator: 'GT', values: [0.2] },
      { field: 'prio__sum__percent_of_total', aggregation: null, operator: 'BETWEEN', values: [1, 2] },
      { field: null, aggregation: 'COUNT', operator: 'GT', values: [5] },
    ]);
  });

  it('explains when Others is not available', () => {
    expect(othersUnavailable(1, false)).toBeNull();
    expect(othersUnavailable(1, true)).toContain('within a group');
    expect(othersUnavailable(0, false)).toContain('a field on the axis');
    expect(othersUnavailable(2, false)).toContain('exactly one');
  });

  it('validates the top N and only asks for Others where the server allows it', () => {
    const t = { field: null as string | null, aggregation: 'COUNT' as const, n: 5, direction: 'TOP' as const, partitionBy: [], others: true };
    expect(topNProblem(t, measures, [])).toBe('Top N needs a field on the axis');
    expect(topNProblem({ ...t, field: 'gone' }, measures, dimensions)).toBe('Pick the value to rank by');
    expect(topNProblem({ ...t, n: 0 }, measures, dimensions)).toContain('from 1 to 1000');
    expect(topNProblem({ ...t, partitionBy: ['proc', 'created__month'] }, measures, dimensions)).toContain('another field');
    expect(activeTopN(null, measures, dimensions)).toBeNull();
    expect(activeTopN({ ...t, n: 0 }, measures, dimensions)).toBeNull();
    // Two dimensions: Others is dropped.
    expect(activeTopN(t, measures, dimensions)).toEqual({ field: null, aggregation: 'COUNT', n: 5, direction: 'TOP', partitionBy: [], others: false });
    expect(activeTopN({ ...t, partitionBy: ['proc', 'nope'], direction: null }, measures, dimensions)).toEqual({
      field: null,
      aggregation: 'COUNT',
      n: 5,
      direction: 'TOP',
      partitionBy: ['proc'],
      others: false,
    });
    expect(activeTopN(t, measures, dimensions.slice(0, 1))?.others).toBeTrue();
  });

  describe('placing errors', () => {
    const w = wells();
    w.values = [
      { field: 'prio', aggregation: 'SUM' },
      { field: 'prio', aggregation: 'SUM' },
      { field: 'prio', aggregation: 'SUM', modifier: { type: 'RANK' } },
    ];
    const ctx = {
      type: 'COLUMN' as const,
      wells: w,
      filters: [
        { field: 'proc', operator: 'EQ' as const, values: [] },
        { field: 'proc', operator: 'EQ' as const, values: ['a'] },
      ],
      sort: [{ field: 'proc', direction: 'ASC' as const }],
      having: [
        { field: 'gone', operator: 'GT' as const, values: ['1'] },
        { field: null, aggregation: 'COUNT' as const, operator: 'GT' as const, values: ['1'] },
      ],
      formulas: [{ name: 'f1', expression: '1' }],
      measureChoices: measureChoices('COLUMN', w, label),
      fieldType: () => 'TEXT' as const,
    };

    it('maps paths through the parts the query kept', () => {
      const placed = placeErrors(
        [
          err('measures[1].modifier'),
          err('dimensions[1].timeGrain'),
          err('having[0]'),
          err('filters[0]'),
          err('sort[0]'),
          err('topN'),
          err('calculatedFields[0].expression'),
          err('measures[0]', { field: 'f1' }),
          err('limit'),
          err('having[5]'),
        ],
        ctx,
      );
      expect(placed.wells.values).toEqual({ 0: 'bad measures[0]', 2: 'bad measures[1].modifier' });
      expect(placed.wells.series).toEqual({ 0: 'bad dimensions[1].timeGrain' });
      expect(placed.having).toEqual({ 1: 'bad having[0]' });
      expect(placed.filters).toEqual({ 1: 'bad filters[0]' });
      expect(placed.sort).toEqual({ 0: 'bad sort[0]' });
      expect(placed.topN).toBe('bad topN');
      expect(placed.formulas['f1'].map((e) => e.message)).toEqual(['bad calculatedFields[0].expression', 'bad measures[0]']);
      expect(placed.general.map((e) => e.path)).toEqual(['limit', 'having[5]']);
      expect(hasPlacedErrors(placed)).toBeTrue();
    });

    it('knows when nothing was placed', () => {
      expect(hasPlacedErrors(noErrors())).toBeFalse();
      expect(hasPlacedErrors(placeErrors([err(null), err('measures[9]'), err('calculatedFields[4]')], ctx))).toBeFalse();
    });
  });
});
