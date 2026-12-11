package com.easybi.metadataio;

/** Who may export and import metadata. Exports only ever contain what the caller can already see. */
final class MetadataRoles {

    /** Catalog readers: every role except VIEWER. */
    static final String READERS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD', 'BI_DEVELOPER', "
            + "'ANALYST', 'AUDITOR')";
    /** Glossary, catalog annotations, relationships and the import history: the business metadata curators. */
    static final String STEWARDS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD')";
    /** Environment bundles carry access policies and whole workspaces. */
    static final String PLATFORM_ADMIN = "hasRole('PLATFORM_ADMIN')";

    private MetadataRoles() {
    }
}
