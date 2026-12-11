package com.easybi.identity;

/** Platform roles (IAM-03). Spring Security authorities are {@code ROLE_<name>}. */
public enum Role {
    PLATFORM_ADMIN,
    DATA_ADMIN,
    DATA_STEWARD,
    BI_DEVELOPER,
    ANALYST,
    VIEWER,
    AUDITOR;

    public String authority() {
        return "ROLE_" + name();
    }
}
