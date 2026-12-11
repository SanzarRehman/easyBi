-- Metadata catalog: the platform's system of record for what exists in the source database
-- (META-01..15, PROF-01, section 6). Every object carries a stable canonical id: source/schema/object[/column].

create extension if not exists pg_trgm;

create table bi_scan_job (
    id            bigint generated always as identity primary key,
    source_id     varchar(60)  not null,
    scan_type     varchar(20)  not null check (scan_type in ('FULL', 'INCREMENTAL')),
    status        varchar(20)  not null check (status in ('RUNNING', 'SUCCEEDED', 'FAILED')),
    triggered_by  varchar(100) not null,
    started_at    timestamptz  not null default now(),
    finished_at   timestamptz,
    source_version varchar(200),
    schemas_found integer,
    tables_found  integer,
    columns_found integer,
    added_count   integer,
    changed_count integer,
    removed_count integer,
    unchanged_count integer,
    error_message varchar(2000)
);
-- At most one running scan per source (prevents overlapping scans).
create unique index ux_scan_job_running on bi_scan_job (source_id) where status = 'RUNNING';
create index ix_scan_job_started on bi_scan_job (started_at desc);

create table bi_schema (
    id            bigint generated always as identity primary key,
    source_id     varchar(60)  not null,
    canonical_id  varchar(500) not null unique,
    name          varchar(200) not null,
    db_comment    text,
    status        varchar(20)  not null default 'ACTIVE' check (status in ('ACTIVE', 'REMOVED')),
    first_seen_scan bigint references bi_scan_job (id),
    last_seen_scan  bigint references bi_scan_job (id),
    removed_at    timestamptz
);

create table bi_table (
    id             bigint generated always as identity primary key,
    schema_id      bigint       not null references bi_schema (id),
    canonical_id   varchar(700) not null unique,
    name           varchar(200) not null,
    object_type    varchar(30)  not null check (object_type in ('TABLE', 'PARTITIONED_TABLE', 'VIEW',
                                                               'MATERIALIZED_VIEW', 'FOREIGN_TABLE')),
    db_comment     text,
    view_definition text,
    row_estimate   bigint,
    size_bytes     bigint,
    column_count   integer      not null default 0,
    fingerprint    varchar(64)  not null,
    status         varchar(20)  not null default 'ACTIVE' check (status in ('ACTIVE', 'REMOVED')),
    first_seen_scan bigint references bi_scan_job (id),
    last_seen_scan  bigint references bi_scan_job (id),
    last_changed_scan bigint references bi_scan_job (id),
    discovered_at  timestamptz  not null default now(),
    updated_at     timestamptz  not null default now(),
    removed_at     timestamptz,
    -- AI-suggested description, kept apart from database-provided metadata (AI-META-01, section 4.3).
    ai_description text,
    ai_status      varchar(20)  not null default 'NONE' check (ai_status in ('NONE', 'SUGGESTED', 'APPROVED', 'REJECTED')),
    -- Words used for full-text search: schema, table and column names split on underscores, plus descriptions.
    search_text    text         not null default '',
    search_vector  tsvector generated always as (to_tsvector('simple', search_text)) stored
);
create index ix_bi_table_schema on bi_table (schema_id);
create index ix_bi_table_search on bi_table using gin (search_vector);
create index ix_bi_table_name_trgm on bi_table using gin (name gin_trgm_ops);

create table bi_column (
    id            bigint generated always as identity primary key,
    table_id      bigint       not null references bi_table (id) on delete cascade,
    canonical_id  varchar(900) not null unique,
    name          varchar(200) not null,
    ordinal       integer      not null,
    data_type     varchar(200) not null,
    char_length   integer,
    numeric_precision integer,
    numeric_scale integer,
    nullable      boolean      not null,
    default_value text,
    db_comment    text,
    ai_description text
);
create index ix_bi_column_table on bi_column (table_id, ordinal);
create index ix_bi_column_name_trgm on bi_column using gin (name gin_trgm_ops);

create table bi_constraint (
    id             bigint generated always as identity primary key,
    table_id       bigint       not null references bi_table (id) on delete cascade,
    name           varchar(200) not null,
    constraint_type varchar(20) not null check (constraint_type in ('PRIMARY_KEY', 'UNIQUE', 'FOREIGN_KEY', 'CHECK')),
    columns        text[]       not null default '{}',
    -- Foreign keys: the referenced object, by canonical id so it resolves even before the target is stored.
    ref_table_canonical_id varchar(700),
    ref_columns    text[],
    definition     text,
    unique (table_id, name)
);
create index ix_bi_constraint_ref on bi_constraint (ref_table_canonical_id) where constraint_type = 'FOREIGN_KEY';

create table bi_index (
    id          bigint generated always as identity primary key,
    table_id    bigint       not null references bi_table (id) on delete cascade,
    name        varchar(200) not null,
    is_unique   boolean      not null,
    is_primary  boolean      not null,
    columns     text[]       not null default '{}',
    definition  text,
    unique (table_id, name)
);

-- Schema change history (META-11, META-12).
create table bi_schema_change (
    id           bigint generated always as identity primary key,
    scan_job_id  bigint       not null references bi_scan_job (id),
    object_type  varchar(20)  not null,
    canonical_id varchar(900) not null,
    change_type  varchar(20)  not null check (change_type in ('ADDED', 'CHANGED', 'REMOVED', 'RESTORED')),
    occurred_at  timestamptz  not null default now()
);
create index ix_schema_change_scan on bi_schema_change (scan_job_id);
create index ix_schema_change_object on bi_schema_change (canonical_id, occurred_at desc);
