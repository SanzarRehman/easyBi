import { MetadataArtifact } from '../api/metadata-io-models';
import { Role } from '../api/models';
import { CATALOG_READERS } from '../auth/roles';

/** Who may export metadata: every catalog reader (a file only holds what the caller can already see). */
export const METADATA_EXPORTERS: readonly Role[] = CATALOG_READERS;
/** Glossary, catalog annotation and relationship imports, and the import history. */
export const METADATA_IMPORTERS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD'];
/** Knowledge packs carry verified examples (questions and their queries): stewards export them too. */
export const KNOWLEDGE_EXPORTERS: readonly Role[] = METADATA_IMPORTERS;
/** Environment bundles carry access policies and whole workspaces. */
export const BUNDLE_IMPORTERS: readonly Role[] = ['PLATFORM_ADMIN'];
/** The ACCESS section of a bundle export (anyone else gets 403). */
export const ACCESS_EXPORTERS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN'];
/** The VIRTUAL_TABLES section of a bundle export: custom SQL tables with their SQL (anyone else gets 403). */
export const VIRTUAL_TABLE_EXPORTERS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN', 'BI_DEVELOPER'];

/** The roles that may import an artifact. */
export function importRoles(artifact: MetadataArtifact): readonly Role[] {
  return artifact === 'BUNDLE' ? BUNDLE_IMPORTERS : METADATA_IMPORTERS;
}
