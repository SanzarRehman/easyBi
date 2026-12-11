package com.easybi.glossary;

/**
 * Who may use the glossary: every catalog reader reads it; data stewards, data administrators and platform
 * administrators write, review and approve.
 */
final class GlossaryRoles {

    static final String READERS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD', 'BI_DEVELOPER', "
            + "'ANALYST', 'AUDITOR')";
    static final String STEWARDS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD')";

    private GlossaryRoles() {
    }
}
