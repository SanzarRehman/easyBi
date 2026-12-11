-- Custom SQL tables ("virtual tables", wave 7b): one read-only SELECT written by a developer or data administrator,
-- catalogued as a table of object type VIRTUAL in the reserved schema "easybi_virtual" of its connection, so
-- datasets, joins and row and column policies use it like any table. The query compiler embeds the SQL as a derived
-- table and applies security on top. Scans never touch these catalog rows.

alter table bi_table drop constraint bi_table_object_type_check;
alter table bi_table add constraint bi_table_object_type_check check (object_type in ('TABLE', 'PARTITIONED_TABLE',
    'VIEW', 'MATERIALIZED_VIEW', 'FOREIGN_TABLE', 'VIRTUAL'));

create table bi_virtual_table (
    id               bigint generated always as identity primary key,
    connection_id    bigint        not null references data_connection (id) on delete cascade,
    name             varchar(63)   not null check (name ~ '^[a-z][a-z0-9_]{0,62}$'),
    description      varchar(2000),
    sql_text         text          not null,
    -- sql_text with its comments blanked out: what EasyBI embeds and runs.
    run_sql          text          not null,
    -- [{name, dataType, nullable}] as last discovered (a LIMIT 0 run of the SQL).
    columns          jsonb         not null default '[]',
    -- OK; SOURCE_CHANGED when the last refresh found different columns (the catalog follows them); ERROR when the
    -- last refresh could not run the SQL (the catalog keeps the previous columns).
    status           varchar(20)   not null default 'OK' check (status in ('OK', 'SOURCE_CHANGED', 'ERROR')),
    -- {added[], removed[], changed[]} of the last refresh that found a difference.
    drift            jsonb,
    last_error       varchar(1000),
    checked_at       timestamptz,
    catalog_table_id bigint references bi_table (id),
    created_by       varchar(100)  not null,
    created_at       timestamptz   not null default now(),
    updated_by       varchar(100)  not null,
    updated_at       timestamptz   not null default now(),
    unique (connection_id, name)
);
create unique index ux_virtual_table_catalog on bi_virtual_table (catalog_table_id);
