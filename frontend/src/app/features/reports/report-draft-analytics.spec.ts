import { draftFromReport, draftQuery, invalidItems, toRequest, updateWellItem } from './report-draft';
import { FIELDS, analyticReport, field, report } from './testing/report-fixtures';

describe('report draft with formulas, modifiers, totals and top N', () => {
  const fields = [...FIELDS, { ...field('band_count', 'Bands', { role: 'MEASURE', dataType: 'NUMBER' }), calculated: 'AGGREGATE' as const }];

  it('loads, and saves again without losing anything', () => {
    const saved = analyticReport();
    const draft = draftFromReport(saved);
    expect(draft.calculatedFields).toEqual(saved.version.query.calculatedFields!);
    expect(draft.having?.length).toBe(1);
    expect(draft.topN?.n).toBe(5);
    expect(draft.options.wells.values[0].modifier).toEqual({ type: 'PERCENT_OF_TOTAL' });
    const request = toRequest(draft, fields, null);
    expect(request.query).toEqual(saved.version.query);
    expect((request.visual.options['wells'] as { values: unknown[] }).values[0]).toEqual(jasmine.objectContaining({ modifier: { type: 'PERCENT_OF_TOTAL' } }));
  });

  it('leaves older reports exactly as they were', () => {
    const old = report();
    const request = toRequest(draftFromReport(old), FIELDS, null);
    expect(request.query).toEqual({ ...old.version.query, filters: request.query.filters });
    expect(Object.keys(request.query)).toEqual(['datasetId', 'dimensions', 'measures', 'filters', 'sort', 'limit']);
  });

  it('drops a removed modifier from the saved options', () => {
    const draft = updateWellItem(draftFromReport(analyticReport()), 'values', 0, { modifier: null });
    expect('modifier' in draft.options.wells.values[0]).toBeFalse();
    expect(draftQuery(draft, fields).measures[0]).toEqual({ field: 'priority', aggregation: 'SUM' });
  });

  it('flags an aggregate formula used as a dimension', () => {
    const draft = draftFromReport(analyticReport());
    const moved = { ...draft, options: { ...draft.options, wells: { ...draft.options.wells, category: [{ field: 'band_count' }] } } };
    expect(invalidItems(moved, fields)).toContain('Bands is an aggregate formula: use it as a value');
  });
});
