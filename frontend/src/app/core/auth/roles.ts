import { Role } from '../api/models';

/** Role groups that decide what each part of the app shows. The backend enforces the same rules. */
export const CATALOG_READERS: readonly Role[] = [
  'PLATFORM_ADMIN',
  'DATA_ADMIN',
  'DATA_STEWARD',
  'BI_DEVELOPER',
  'ANALYST',
  'AUDITOR',
];
export const SCAN_OPERATORS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN'];
export const SOURCE_ADMINS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN'];
/** Get data: connections, file and API imports (/api/connections). */
export const CONNECTION_ADMINS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN'];
export const ACCESS_ADMINS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN'];
export const USER_ADMINS: readonly Role[] = ['PLATFORM_ADMIN'];
/** Business glossary: every catalog reader reads it (VIEWER gets 403); these roles write and approve terms. */
export const GLOSSARY_READERS: readonly Role[] = CATALOG_READERS;
export const GLOSSARY_STEWARDS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD'];
export const WORKSPACE_CREATORS: readonly Role[] = ['PLATFORM_ADMIN', 'BI_DEVELOPER', 'DATA_ADMIN'];
/** "View SQL" in the report designer (POST /api/query/explain). */
export const QUERY_EXPLAINERS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN', 'BI_DEVELOPER'];

export const ROLE_LABELS: Record<Role, string> = {
  PLATFORM_ADMIN: 'Platform admin',
  DATA_ADMIN: 'Data admin',
  DATA_STEWARD: 'Data steward',
  BI_DEVELOPER: 'BI developer',
  ANALYST: 'Analyst',
  VIEWER: 'Viewer',
  AUDITOR: 'Auditor',
};

export function hasAnyRole(userRoles: readonly Role[] | null | undefined, required: readonly Role[]): boolean {
  if (!userRoles) {
    return false;
  }
  return required.length === 0 || required.some((role) => userRoles.includes(role));
}

/** Generate and review AI descriptions of catalog tables (the screen also explains how to turn AI on). */
export const AI_DESCRIPTION_ADMINS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN'];
