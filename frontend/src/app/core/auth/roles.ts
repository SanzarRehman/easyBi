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

/** Custom SQL tables: these roles read them (GET /api/virtual-tables). */
export const VIRTUAL_TABLE_READERS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN', 'BI_DEVELOPER', 'DATA_STEWARD', 'AUDITOR'];
/** Custom SQL bypasses the policies of the tables it reads: only these roles check, create, change and delete them. */
export const VIRTUAL_TABLE_AUTHORS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN'];
/** Import mode: copies of live database tables (/api/connections/{id}/copy). */
export const COPY_ADMINS: readonly Role[] = CONNECTION_ADMINS;
/** Search & embeddings and Accuracy (eval) under Admin. */
export const AI_ADMINS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN'];
/** Admin → AI settings: providers, base URLs and keys of the AI channels (the base URL can reach internal hosts). */
export const AI_SETTINGS_ADMINS: readonly Role[] = ['PLATFORM_ADMIN'];
/** Admin → Public embeds: every public embed token on the server (list and revoke). */
export const EMBED_ADMINS: readonly Role[] = ['PLATFORM_ADMIN'];

/** Admin → Email settings (the SMTP server can reach hosts inside the network). */
export const MAIL_SETTINGS_ADMINS: readonly Role[] = ['PLATFORM_ADMIN'];
/** Set up data (/setup, /api/setup): stewards and administrators; scans and preparing stay with administrators. */
export const SETUP_ROLES: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD'];
