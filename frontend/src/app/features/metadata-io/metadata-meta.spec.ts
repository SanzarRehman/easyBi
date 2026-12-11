import { ApiError } from '@core/http/api-error';
import { importRoles } from '@core/metadata/metadata-roles';
import {
  artifactParam,
  blockingRows,
  changingRows,
  countsSentence,
  derivedKey,
  exportErrorMessage,
  fileProblem,
  filterPlan,
  importErrorMessage,
  nothingToChange,
  parseKeys,
  sortPlan,
} from './metadata-meta';
import { countsOf, csvFile, planRow } from './testing/metadata-fixtures';

describe('metadata-meta', () => {
  it('reads ?artifact= and knows who may import what', () => {
    expect(artifactParam('GLOSSARY')).toBe('GLOSSARY');
    expect(artifactParam('glossary')).toBeNull();
    expect(artifactParam(undefined)).toBeNull();
    expect(importRoles('BUNDLE')).toEqual(['PLATFORM_ADMIN']);
    expect(importRoles('CATALOG')).toEqual(['PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD']);
  });

  it('checks the file against the artifact before uploading', () => {
    expect(fileProblem(csvFile('g.csv'), 'GLOSSARY')).toBeNull();
    expect(fileProblem(csvFile('G.XLSX'), 'GLOSSARY')).toBeNull();
    expect(fileProblem(csvFile('g.xls'), 'GLOSSARY')).toContain('.xls');
    expect(fileProblem(csvFile('r.xlsx'), 'RELATIONSHIPS')).toBe('Relationships imports take CSV; “r.xlsx” is not one.');
    expect(fileProblem(csvFile('b.json'), 'BUNDLE')).toBeNull();
    expect(fileProblem(csvFile('b.json', ''), 'BUNDLE')).toBe('The file is empty.');
  });

  it('turns import failures into friendly messages', () => {
    expect(importErrorMessage(new ApiError(403, 'Forbidden'), 'BUNDLE')).toContain('Only platform administrators');
    expect(importErrorMessage(new ApiError(403, 'Forbidden'), 'CATALOG')).toContain('import catalog annotations');
    expect(importErrorMessage(new ApiError(413, 'The request is too large.'), 'GLOSSARY')).toContain('larger than the import limit (20 MB');
    expect(importErrorMessage(new ApiError(413, 'The file is larger than 5 MB', { detail: 'The file is larger than 5 MB' }), 'GLOSSARY')).toBe('The file is larger than 5 MB');
    expect(importErrorMessage(new ApiError(400, 'Sheet Terms: column key is missing', { detail: 'Sheet Terms: column key is missing' }), 'GLOSSARY')).toBe('Sheet Terms: column key is missing');
    expect(exportErrorMessage(new ApiError(403, 'x'))).toBe('You do not have permission to export this.');
    expect(exportErrorMessage(new ApiError(403, 'ACCESS needs an admin', { detail: 'ACCESS needs an admin' }))).toBe('ACCESS needs an admin');
  });

  it('summarises counts', () => {
    const counts = countsOf([planRow(), planRow({ action: 'UPDATE' }), planRow({ action: 'UNCHANGED' }), planRow({ action: 'CONFLICT' }), planRow({ action: 'ERROR' }), planRow({ action: 'ERROR' })]);
    expect(countsSentence(counts)).toBe('1 to create, 1 to update, 1 unchanged, 1 conflict, 2 errors');
    expect(countsSentence({ ...counts, conflict: 2, error: 1 }, true)).toBe('1 created, 1 updated, 1 unchanged, 2 conflicts, 1 error');
    expect(countsSentence(countsOf([]))).toBe('No rows');
    expect(blockingRows(counts)).toBe(3);
    expect(changingRows(counts)).toBe(2);
    expect(blockingRows(null)).toBe(0);
    expect(changingRows(undefined)).toBe(0);
    expect(nothingToChange(countsOf([planRow({ action: 'UNCHANGED' })]))).toBeTrue();
    expect(nothingToChange(countsOf([]))).toBeFalse();
    expect(nothingToChange(counts)).toBeFalse();
  });

  it('puts errors, then conflicts first and filters by action and text', () => {
    const rows = [
      planRow({ row: 1, ref: 'a' }),
      planRow({ row: 2, ref: 'b', action: 'CONFLICT', reason: 'Name taken' }),
      planRow({ row: 3, ref: 'c', action: 'ERROR', reason: 'Unknown domain' }),
      planRow({ row: 4, ref: 'd', action: 'UPDATE', changes: ['definition'], sheet: 'Mappings' }),
      planRow({ row: 5, ref: 'e', action: 'ERROR' }),
    ];
    expect(sortPlan(rows).map((r) => r.row)).toEqual([3, 5, 2, 1, 4]);
    expect(filterPlan(rows, { actions: [], text: '' }).length).toBe(5);
    expect(filterPlan(rows, { actions: ['ERROR', 'CONFLICT'], text: '' }).map((r) => r.row)).toEqual([2, 3, 5]);
    expect(filterPlan(rows, { actions: [], text: ' DEFINITION ' }).map((r) => r.row)).toEqual([4]);
    expect(filterPlan(rows, { actions: [], text: 'unknown' }).map((r) => r.row)).toEqual([3]);
    expect(filterPlan(rows, { actions: ['CREATE'], text: 'mappings' })).toEqual([]);
  });

  it('derives keys like the server and parses typed keys', () => {
    expect(derivedKey('Sales Team')).toBe('sales_team');
    expect(derivedKey('Net Revenue (EUR)')).toBe('net_revenue_eur');
    expect(derivedKey('Café Ventes')).toBe('cafe_ventes');
    expect(derivedKey('2026 plan')).toBe('x_2026_plan');
    expect(derivedKey('!!!')).toBe('x');
    expect(derivedKey('a'.repeat(39) + ' b')).toBe('a'.repeat(39));
    expect(parseKeys(' sales, finance\nsales  ops ')).toEqual(['sales', 'finance', 'ops']);
    expect(parseKeys('')).toEqual([]);
  });
});
