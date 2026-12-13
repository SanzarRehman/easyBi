import { copySourceName, deriveKey, filterConnections, formatMillis, groupTypes, importKind, isLive, sanitizeName, suggestTableName, typeLabel } from './connector-meta';
import { connectorIconSpec } from './connector-icon.component';
import { TYPES, connection, copyConnection, csvConnection, restConnection } from './testing/connection-fixtures';

describe('connector meta', () => {
  it('derives keys like the server (before uniqueness suffixes)', () => {
    expect(deriveKey('Sales DW (EU)')).toBe('sales_dw_eu');
    expect(deriveKey('2024 budget')).toBe('c_2024_budget');
    expect(deriveKey('  ')).toBe('');
    expect(deriveKey('x'.repeat(50) + '_y')).toHaveSize(36);
    expect(deriveKey('a'.repeat(35) + '__b')).toBe('a'.repeat(35));
  });

  it('sanitizes table names: accents dropped, a-z0-9_, starting with a letter, ≤ 63', () => {
    expect(sanitizeName('Crème brûlée')).toBe('creme_brulee');
    expect(sanitizeName('1st')).toBe('c_1st');
    expect(sanitizeName('***')).toBe('');
    expect(sanitizeName('a'.repeat(70))).toHaveSize(63);
    expect(suggestTableName('Sales 2024 (final).csv')).toBe('sales_2024_final');
    expect(suggestTableName('###.csv')).toBe('imported_data');
  });

  it('tells live from import sources', () => {
    expect(isLive(connection())).toBeTrue();
    expect(importKind(connection())).toBeNull();
    expect(importKind(csvConnection())).toBe('file');
    expect(importKind(restConnection())).toBe('api');
    expect(importKind(copyConnection())).toBe('copy');
    // BigQuery and Athena are databases whose tables are copied in, like an API request.
    expect(importKind({ type: 'BIGQUERY', category: 'DATABASE', capabilities: ['IMPORT', 'REFRESH_SCHEDULE'] })).toBe('api');
    expect(isLive({ type: 'BIGQUERY', category: 'DATABASE', capabilities: ['IMPORT', 'REFRESH_SCHEDULE'] })).toBeFalse();
  });

  it('labels a database copy and finds the name of its source', () => {
    expect(typeLabel(copyConnection())).toBe('Database copy');
    expect(typeLabel(connection())).toBe('PostgreSQL');
    expect(typeLabel({ type: 'X', typeDisplayName: null })).toBe('X');
    expect(copySourceName('Sales DW (copy)')).toBe('Sales DW');
    expect(copySourceName('Sales DW')).toBe('Sales DW');
  });

  it('groups types by category in gallery order and searches name, type and description', () => {
    expect(groupTypes(TYPES, '').map((g) => [g.label, g.types.length])).toEqual([
      ['Databases', 2],
      ['Files', 2],
      ['Online services', 1],
    ]);
    expect(groupTypes(TYPES, 'json').map((g) => g.types.map((t) => t.type))).toEqual([['REST_API']]);
    expect(groupTypes(TYPES, 'files').map((g) => g.category)).toEqual(['FILE']);
    expect(groupTypes(TYPES, 'nothing like this')).toEqual([]);
  });

  it('filters connections by category and text', () => {
    const list = [connection(), csvConnection(), restConnection()];
    expect(filterConnections(list, '', '').length).toBe(3);
    expect(filterConnections(list, 'FILE', '').map((c) => c.key)).toEqual(['budgets']);
    expect(filterConnections(list, '', 'SHOP').map((c) => c.key)).toEqual(['shop_api']);
    expect(filterConnections(list, '', 'postgresql').map((c) => c.key)).toEqual(['sales_dw']);
    expect(filterConnections(list, 'ONLINE', 'sales')).toEqual([]);
  });

  it('formats durations', () => {
    expect(formatMillis(null)).toBe('—');
    expect(formatMillis(340)).toBe('340 ms');
    expect(formatMillis(1234)).toBe('1.2 s');
    expect(formatMillis(125_000)).toBe('2 min 5 s');
    expect(formatMillis(120_000)).toBe('2 min');
  });

  it('icons: a known type has its own pictogram, others fall back by category', () => {
    expect(connectorIconSpec('CSV', 'FILE').label).toBe('CSV');
    expect(connectorIconSpec('ORACLE', 'DATABASE')).toEqual(jasmine.objectContaining({ glyph: 'cylinder', label: 'ORA' }));
    expect(connectorIconSpec('SNOWFLAKE', 'DATABASE').label).toBe('SNOW');
    expect(connectorIconSpec('BIGQUERY', 'DATABASE').glyph).toBe('cloud');
    expect(connectorIconSpec('GOOGLE_SHEETS', 'ONLINE')).toEqual(jasmine.objectContaining({ glyph: 'grid', label: 'Sheet' }));
    expect(connectorIconSpec('X', 'ONLINE').glyph).toBe('cloud');
    expect(connectorIconSpec(null, null).label).toBe('DB');
  });
});
