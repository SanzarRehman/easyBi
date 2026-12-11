// Live checks of one formula while it is edited, through the server (the only judge of a formula):
// - dataset formulas: POST /api/datasets/validate with the dataset request and the formula in its place;
// - report (ad hoc) formulas: POST /api/query/validate with a probe query that uses the formula as a dimension
//   (row formulas), or as a measure when the server says it is an aggregate.
// Both answer the formula's type and kind, or the errors that concern it.

import {
  Aggregation,
  ApiFieldError,
  CalculatedFieldRequest,
  CalculationKind,
  DatasetRequest,
  FieldDataType,
  FieldFormat,
  FieldRole,
  QueryCalculatedField,
  QueryDefinition,
} from '@core/api/models';
import { apiFieldErrors } from '@core/http/api-error';
import { Observable, catchError, map, of, switchMap } from 'rxjs';

/** A formula being edited. role, aggregation and format null = decided by the server from the formula. */
export interface FormulaDraft {
  name: string;
  label: string;
  description: string | null;
  expression: string;
  role: FieldRole | null;
  aggregation: Aggregation | null;
  format: FieldFormat | null;
}

export interface FormulaCheck {
  dataType: FieldDataType | null;
  kind: CalculationKind | null;
  /** Problems of this formula (formula text, name, role, aggregation). */
  errors: ApiFieldError[];
  /** A problem elsewhere in the request that stopped the server from checking this formula. */
  note: string | null;
}

export type FormulaChecker = (draft: FormulaDraft) => Observable<FormulaCheck>;

const PATH = /^calculatedFields\[(\d+)\]/;

/** Index of the calculated field a path points at (`calculatedFields[2].expression` → 2), or null. */
export function calcIndex(path: string | null | undefined): number | null {
  const m = path ? PATH.exec(path) : null;
  return m ? Number(m[1]) : null;
}

/**
 * Splits server errors into those of the formula at `index` (named `name`) and the rest. An error inside another
 * formula that this one uses keeps its message (prefixed with that formula's name) but loses its position, so it
 * is never underlined in the wrong text.
 */
export function errorsFor(errors: readonly ApiFieldError[], index: number, name: string): { mine: ApiFieldError[]; others: ApiFieldError[] } {
  const mine: ApiFieldError[] = [];
  const others: ApiFieldError[] = [];
  for (const e of errors) {
    const at = calcIndex(e.path);
    const own = at === index || (at === null && e.field === name);
    if (!own) {
      others.push(e);
    } else if (e.field && e.field !== name) {
      mine.push({ ...e, message: `In '${e.field}': ${e.message}`, position: null, length: null });
    } else {
      mine.push(e);
    }
  }
  return { mine, others };
}

export function toCalculatedFieldRequest(d: FormulaDraft): CalculatedFieldRequest {
  return {
    name: d.name,
    label: d.label.trim() || null,
    description: d.description?.trim() || null,
    expression: d.expression,
    role: d.role,
    aggregation: d.aggregation,
    format: d.format,
  };
}

/** Checks a dataset formula placed at `index` of `others` (the dataset's other formulas, in order). */
export function datasetFormulaChecker(
  validate: (request: DatasetRequest) => Observable<{ calculatedFields?: { name: string; dataType: FieldDataType | null; kind: CalculationKind | null; error: ApiFieldError | null }[] }>,
  request: DatasetRequest,
  others: readonly CalculatedFieldRequest[],
  index: number,
): FormulaChecker {
  return (draft) => {
    const list = [...others];
    list.splice(index, 0, toCalculatedFieldRequest(draft));
    return validate({ ...request, name: request.name || 'Untitled', calculatedFields: list }).pipe(
      map((v): FormulaCheck => {
        const view = v.calculatedFields?.find((c) => c.name === draft.name);
        return { dataType: view?.dataType ?? null, kind: view?.kind ?? null, errors: view?.error ? [view.error] : [], note: null };
      }),
      catchError((e: unknown) => {
        const { mine, others: rest } = errorsFor(apiFieldErrors(e), index, draft.name);
        return of<FormulaCheck>({ dataType: null, kind: null, errors: mine, note: mine.length ? null : (rest[0]?.message ?? null) });
      }),
    );
  };
}

function probe(datasetId: number, list: QueryCalculatedField[], name: string, asMeasure: boolean): QueryDefinition {
  return {
    datasetId,
    dimensions: asMeasure ? [] : [{ field: name, timeGrain: null }],
    measures: asMeasure ? [{ field: name, aggregation: null }] : [],
    filters: [],
    sort: [],
    limit: 1,
    calculatedFields: list,
  };
}

export function toQueryCalculatedField(d: Pick<FormulaDraft, 'name' | 'label' | 'expression' | 'format'>): QueryCalculatedField {
  return { name: d.name, expression: d.expression, label: d.label.trim() || null, format: d.format ?? null };
}

/**
 * Checks a report formula through /api/query/validate: first as a dimension (a row formula answers with its own
 * type), then, when the server says it is an aggregate, as a measure.
 */
export function queryFormulaChecker(
  validate: (definition: QueryDefinition) => Observable<{ columns: { dataType: FieldDataType }[] }>,
  datasetId: number,
  others: readonly QueryCalculatedField[],
): FormulaChecker {
  return (draft) => {
    const list = [...others, toQueryCalculatedField(draft)];
    const index = list.length - 1;
    const failed = (e: unknown): Observable<FormulaCheck> => {
      const { mine, others: rest } = errorsFor(apiFieldErrors(e), index, draft.name);
      const errors = mine.length ? mine : rest.filter((x) => calcIndex(x.path) === null);
      return of({ dataType: null, kind: null, errors, note: errors.length ? null : (rest[0]?.message ?? null) });
    };
    return validate(probe(datasetId, list, draft.name, false)).pipe(
      map((v): FormulaCheck => ({ dataType: v.columns[0]?.dataType ?? null, kind: 'ROW', errors: [], note: null })),
      catchError((e: unknown) => {
        const errors = apiFieldErrors(e);
        if (!errors.some((x) => x.code === 'AGGREGATE_AS_DIMENSION')) return failed(e);
        return validate(probe(datasetId, list, draft.name, true)).pipe(
          map((v): FormulaCheck => ({ dataType: v.columns[0]?.dataType ?? null, kind: 'AGGREGATE', errors: [], note: null })),
          catchError(failed),
        );
      }),
    );
  };
}

/** Type and kind of each report formula (for the field list after a saved report is opened). */
export function describeQueryFormulas(
  validate: (definition: QueryDefinition) => Observable<{ columns: { dataType: FieldDataType }[] }>,
  datasetId: number,
  formulas: readonly QueryCalculatedField[],
): Observable<Record<string, FormulaCheck>> {
  if (!formulas.length) return of({});
  const checks = formulas.map((f) => {
    const others = formulas.filter((x) => x.name !== f.name);
    const draft: FormulaDraft = { name: f.name, label: f.label ?? '', description: null, expression: f.expression, role: null, aggregation: null, format: f.format ?? null };
    return queryFormulaChecker(validate, datasetId, others)(draft).pipe(map((c) => [f.name, c] as const));
  });
  return checks.reduce<Observable<Record<string, FormulaCheck>>>(
    (acc, next) => acc.pipe(switchMap((all) => next.pipe(map(([name, c]) => ({ ...all, [name]: c }))))),
    of({}),
  );
}
