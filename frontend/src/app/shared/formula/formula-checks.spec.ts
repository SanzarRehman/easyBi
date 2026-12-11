import { HttpErrorResponse } from '@angular/common/http';
import { ApiFieldError, DatasetRequest, QueryDefinition } from '@core/api/models';
import { firstValueFrom, of, throwError } from 'rxjs';
import { FormulaDraft, calcIndex, datasetFormulaChecker, describeQueryFormulas, errorsFor, queryFormulaChecker, toCalculatedFieldRequest } from './formula-checks';

function err(patch: Partial<ApiFieldError>): ApiFieldError {
  return { code: 'SYNTAX_ERROR', message: 'Bad', path: null, field: null, position: null, length: null, ...patch };
}

function problem(errors: ApiFieldError[], status = 400): HttpErrorResponse {
  return new HttpErrorResponse({ status, error: { title: 'Bad Request', detail: errors[0]?.message ?? 'Bad', errors } });
}

const draft: FormulaDraft = { name: 'margin', label: 'Margin ', description: ' ', expression: 'SUM([a])', role: null, aggregation: null, format: 'CURRENCY' };

const request: DatasetRequest = { workspaceId: 1, name: '', description: null, tables: [{ tableId: 3 }], fields: null };

describe('formula checks', () => {
  it('reads the formula index of a path', () => {
    expect(calcIndex('calculatedFields[12].expression')).toBe(12);
    expect(calcIndex('measures[0]')).toBeNull();
    expect(calcIndex(null)).toBeNull();
  });

  it('splits errors into this formula and the rest, without underlining another formula', () => {
    const { mine, others } = errorsFor(
      [
        err({ path: 'calculatedFields[1].expression', field: 'margin', position: 4, length: 3 }),
        err({ path: 'calculatedFields[1].expression', field: 'base', message: 'Nope', position: 2, length: 1 }),
        err({ path: null, field: 'margin', message: 'By field' }),
        err({ path: 'calculatedFields[0].expression', field: 'other' }),
      ],
      1,
      'margin',
    );
    expect(mine.map((e) => e.message)).toEqual(['Bad', "In 'base': Nope", 'By field']);
    expect(mine[1].position).toBeNull();
    expect(others.length).toBe(1);
  });

  it('builds the dataset request of a formula', () => {
    expect(toCalculatedFieldRequest(draft)).toEqual({ name: 'margin', label: 'Margin', description: null, expression: 'SUM([a])', role: null, aggregation: null, format: 'CURRENCY' });
  });

  describe('dataset formulas', () => {
    it('places the formula among the others and reads its type and kind', async () => {
      const validate = jasmine.createSpy('validate').and.returnValue(
        of({ calculatedFields: [{ name: 'margin', dataType: 'NUMBER', kind: 'AGGREGATE', error: null }] }),
      );
      const check = datasetFormulaChecker(validate, request, [{ name: 'a1', expression: '1' }, { name: 'a2', expression: '2' }], 1);
      expect(await firstValueFrom(check(draft))).toEqual({ dataType: 'NUMBER', kind: 'AGGREGATE', errors: [], note: null });
      const sent = validate.calls.mostRecent().args[0] as DatasetRequest;
      expect(sent.name).toBe('Untitled');
      expect(sent.calculatedFields!.map((c) => c.name)).toEqual(['a1', 'margin', 'a2']);
    });

    it('returns an error the server stored on the formula', async () => {
      const stored = err({ code: 'UNKNOWN_FIELD' });
      const check = datasetFormulaChecker(() => of({ calculatedFields: [{ name: 'margin', dataType: null, kind: null, error: stored }] }), request, [], 0);
      expect((await firstValueFrom(check(draft))).errors).toEqual([stored]);
      const none = datasetFormulaChecker(() => of({}), request, [], 0);
      expect(await firstValueFrom(none(draft))).toEqual({ dataType: null, kind: null, errors: [], note: null });
    });

    it('maps a 400 to the formula, or to a note when another part of the request failed', async () => {
      const mine = datasetFormulaChecker(() => throwError(() => problem([err({ path: 'calculatedFields[0].expression', position: 1, length: 2 })])), request, [], 0);
      expect((await firstValueFrom(mine(draft))).errors[0].position).toBe(1);
      const other = datasetFormulaChecker(() => throwError(() => problem([err({ path: 'tables[1]', message: 'Join broken' })])), request, [], 0);
      expect(await firstValueFrom(other(draft))).toEqual({ dataType: null, kind: null, errors: [], note: 'Join broken' });
    });
  });

  describe('report formulas', () => {
    it('checks a row formula as a dimension', async () => {
      const validate = jasmine.createSpy('validate').and.returnValue(of({ columns: [{ dataType: 'TEXT' }] }));
      const check = queryFormulaChecker(validate, 4, [{ name: 'x', expression: '1' }]);
      expect(await firstValueFrom(check(draft))).toEqual({ dataType: 'TEXT', kind: 'ROW', errors: [], note: null });
      const q = validate.calls.mostRecent().args[0] as QueryDefinition;
      expect(q.dimensions).toEqual([{ field: 'margin', timeGrain: null }]);
      expect(q.calculatedFields!.map((c) => c.name)).toEqual(['x', 'margin']);
    });

    it('checks an aggregate formula as a measure after the server says so', async () => {
      const validate = jasmine.createSpy('validate').and.callFake((q: QueryDefinition) =>
        q.dimensions.length ? throwError(() => problem([err({ code: 'AGGREGATE_AS_DIMENSION', path: 'dimensions[0]' })])) : of({ columns: [{ dataType: 'NUMBER' }] }),
      );
      const check = queryFormulaChecker(validate, 4, []);
      expect(await firstValueFrom(check(draft))).toEqual({ dataType: 'NUMBER', kind: 'AGGREGATE', errors: [], note: null });
      expect(validate).toHaveBeenCalledTimes(2);
    });

    it('returns the formula errors, and other errors that are not about another formula', async () => {
      const bad = queryFormulaChecker(() => throwError(() => problem([err({ path: 'calculatedFields[0].expression', position: 0, length: 1 })])), 4, []);
      expect((await firstValueFrom(bad(draft))).errors.length).toBe(1);
      const masked = queryFormulaChecker(() => throwError(() => problem([err({ code: 'FIELD_MASKED', path: 'dimensions[0]' })], 403)), 4, []);
      expect((await firstValueFrom(masked(draft))).errors[0].code).toBe('FIELD_MASKED');
      const elsewhere = queryFormulaChecker(() => throwError(() => problem([err({ path: 'calculatedFields[0].expression', field: 'x', message: 'x is broken' })])), 4, [{ name: 'x', expression: '?' }]);
      expect(await firstValueFrom(elsewhere(draft))).toEqual({ dataType: null, kind: null, errors: [], note: 'x is broken' });
    });

    it('describes every formula of a saved report', async () => {
      expect(await firstValueFrom(describeQueryFormulas(() => of({ columns: [] }), 4, []))).toEqual({});
      const validate = (q: QueryDefinition) => of({ columns: [{ dataType: q.dimensions[0].field === 'a' ? ('NUMBER' as const) : ('DATE' as const) }] });
      const all = await firstValueFrom(describeQueryFormulas(validate, 4, [{ name: 'a', expression: '1' }, { name: 'b', expression: 'TODAY()', label: 'B' }]));
      expect(all['a'].dataType).toBe('NUMBER');
      expect(all['b']).toEqual({ dataType: 'DATE', kind: 'ROW', errors: [], note: null });
    });
  });
});
