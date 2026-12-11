import { ALL_ROLES } from '../api/models';
import { CATALOG_READERS, ROLE_LABELS, hasAnyRole } from './roles';

describe('roles', () => {
  it('hasAnyRole matches any required role', () => {
    expect(hasAnyRole(['ANALYST'], ['ANALYST', 'VIEWER'])).toBeTrue();
    expect(hasAnyRole(['VIEWER'], ['PLATFORM_ADMIN'])).toBeFalse();
  });

  it('an empty requirement means any signed-in user', () => {
    expect(hasAnyRole(['VIEWER'], [])).toBeTrue();
  });

  it('no roles (signed out) never matches', () => {
    expect(hasAnyRole(null, [])).toBeFalse();
    expect(hasAnyRole(undefined, ['ANALYST'])).toBeFalse();
  });

  it('viewers do not read the physical catalog (as in the backend)', () => {
    expect(CATALOG_READERS).not.toContain('VIEWER');
  });

  it('every role has a label', () => {
    for (const role of ALL_ROLES) {
      expect(ROLE_LABELS[role]).toBeTruthy();
    }
  });
});
