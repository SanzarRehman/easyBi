-- Import mode for live databases: chosen tables of a PostgreSQL, MySQL/MariaDB or SQL Server connection are copied
-- into the managed data store, under a companion connection of type DATABASE_COPY (one per live connection), so
-- they are catalogued and queried like CSV, Excel and API imports and can be joined with them.

alter table data_import_table drop constraint data_import_table_source_kind_check;
alter table data_import_table add constraint data_import_table_source_kind_check
    check (source_kind in ('CSV', 'EXCEL', 'REST_API', 'DATABASE'));

-- The live connection a companion copy connection copies from.
create table data_copy_link (
    copy_connection_id   bigint primary key references data_connection (id) on delete cascade,
    source_connection_id bigint not null unique references data_connection (id) on delete cascade
);

-- One copied table: where it comes from, its row limit, and its catalog id, by which the access planner applies
-- the source table's row and column policies to the copy as well. The row outlives a deleted source connection
-- (source_connection_id becomes null), so the copy stays covered by the source's policies.
create table data_copy_table (
    import_table_id      bigint primary key references data_import_table (id) on delete cascade,
    source_connection_id bigint        references data_connection (id) on delete set null,
    source_table_id      bigint        not null references bi_table (id),
    source_canonical_id  varchar(1000) not null,
    target_canonical_id  varchar(1000) not null unique,
    row_limit            bigint        not null check (row_limit > 0),
    truncated            boolean       not null default false,
    size_bytes           bigint
);
create index ix_copy_table_source on data_copy_table (source_table_id);
