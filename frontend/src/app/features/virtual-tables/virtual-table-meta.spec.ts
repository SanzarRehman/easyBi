import { STATUS_HINTS, driftSummary, isVirtualObject, isVirtualSchema, nameError } from './virtual-table-meta';

describe('virtual table meta', () => {
  it('checks names like table names', () => {
    expect(nameError('')).toBe('Enter a name.');
    expect(nameError('  ')).toBe('Enter a name.');
    expect(nameError('Open tasks')).toContain('lower-case');
    expect(nameError('1tasks')).toContain('lower-case');
    expect(nameError('open_tasks_2')).toBeNull();
  });

  it('knows custom SQL objects by type or schema', () => {
    expect(isVirtualObject('VIRTUAL')).toBeTrue();
    expect(isVirtualObject('TABLE', 'easybi_virtual')).toBeTrue();
    expect(isVirtualObject('TABLE', 'public')).toBeFalse();
    expect(isVirtualObject(null)).toBeFalse();
    expect(isVirtualSchema('easybi_virtual')).toBeTrue();
    expect(isVirtualSchema('public')).toBeFalse();
  });

  it('summarises drift', () => {
    expect(driftSummary(null)).toBeNull();
    expect(driftSummary({ added: [], removed: [], changed: [] })).toBeNull();
    expect(driftSummary({ added: ['a', 'b'], removed: ['c'], changed: ['d'] })).toBe('2 added, 1 removed, 1 changed type');
  });

  it('explains every status', () => {
    expect(Object.keys(STATUS_HINTS).sort()).toEqual(['ERROR', 'OK', 'SOURCE_CHANGED']);
  });
});
