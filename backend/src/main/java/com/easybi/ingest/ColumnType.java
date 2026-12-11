package com.easybi.ingest;

/** Column types of imported tables and the PostgreSQL type each is stored as. */
public enum ColumnType {
    INTEGER("bigint"), NUMBER("numeric"), DATE("date"), TIMESTAMP("timestamp"), BOOLEAN("boolean"), TEXT("text");

    private final String sqlType;

    ColumnType(String sqlType) {
        this.sqlType = sqlType;
    }

    public String sqlType() {
        return sqlType;
    }
}
