-- Relationship registry, view lineage, graph sync history, column profiles and failed scan objects
-- (KG-01..12, META-07, META-15, PROF-01).
--
-- The platform database is the system of record; Neo4j is only a projection rebuilt from these tables. Columns are
-- referenced by name (bi_column rows are rewritten when a table changes), tables by id plus canonical id.

-- ---- relationships ------------------------------------------------------------------------------------------------

-- A join between two catalog tables of one connection. "source" is the referencing side (the foreign-key side),
-- "target" the referenced side; cardinality is seen from the source (MANY_TO_ONE: many source rows share one target
-- row). signature identifies the join whatever its direction, so a rescan, a second discovery method or a human
-- never creates a duplicate.
create table bi_relationship (
    id                        bigint generated always as identity primary key,
    key                       varchar(80)   not null unique check (key ~ '^[a-z][a-z0-9_.-]{0,79}$'),
    source_id                 varchar(60)   not null,
    signature                 varchar(64)   not null unique,
    source_table_id           bigint        not null references bi_table (id),
    source_table_canonical_id varchar(700)  not null,
    source_columns            text[]        not null check (cardinality(source_columns) > 0),
    target_table_id           bigint        not null references bi_table (id),
    target_table_canonical_id varchar(700)  not null,
    target_columns            text[]        not null,
    cardinality               varchar(20)   not null
        check (cardinality in ('MANY_TO_ONE', 'ONE_TO_ONE', 'ONE_TO_MANY', 'MANY_TO_MANY')),
    discovery_method          varchar(30)   not null
        check (discovery_method in ('DATABASE_CONSTRAINT', 'VIEW_LINEAGE', 'NAME_INFERENCE', 'VALUE_PROFILE',
                                    'AI_SUGGESTION', 'HUMAN_DEFINED')),
    confidence                numeric(4, 3) not null check (confidence >= 0 and confidence <= 1),
    state                     varchar(20)   not null
        check (state in ('VERIFIED', 'PENDING_REVIEW', 'REJECTED', 'INFERRED')),
    evidence                  jsonb         not null default '{}',
    constraint_name           varchar(200),
    note                      varchar(1000),
    reviewed_by               varchar(100),
    reviewed_at               timestamptz,
    created_by                varchar(100)  not null,
    created_at                timestamptz   not null default now(),
    updated_at                timestamptz   not null default now(),
    last_seen_scan            bigint references bi_scan_job (id),
    check (cardinality(source_columns) = cardinality(target_columns)),
    -- Inferred joins are never certain.
    check (discovery_method in ('DATABASE_CONSTRAINT', 'HUMAN_DEFINED') or confidence < 1)
);
create index ix_relationship_source_table on bi_relationship (source_table_id);
create index ix_relationship_target_table on bi_relationship (target_table_id);
create index ix_relationship_state on bi_relationship (source_id, state, discovery_method);

-- View → base object dependencies read from the source's own metadata (never parsed from SQL). VERIFIED.
create table bi_view_dependency (
    id                bigint generated always as identity primary key,
    source_id         varchar(60)   not null,
    view_table_id     bigint        not null references bi_table (id),
    view_canonical_id varchar(700)  not null,
    -- Null while the base object is not in the catalog (another schema, filtered out).
    base_table_id     bigint references bi_table (id),
    base_canonical_id varchar(700)  not null,
    state             varchar(20)   not null default 'VERIFIED' check (state in ('VERIFIED')),
    last_seen_scan    bigint references bi_scan_job (id),
    created_at        timestamptz   not null default now(),
    updated_at        timestamptz   not null default now(),
    unique (view_canonical_id, base_canonical_id)
);
create index ix_view_dependency_base on bi_view_dependency (base_canonical_id);

-- ---- graph projection --------------------------------------------------------------------------------------------

create table bi_graph_sync (
    id            bigint generated always as identity primary key,
    mode          varchar(20)   not null check (mode in ('FULL', 'PARTITION')),
    partitions    text[]        not null default '{}',
    status        varchar(20)   not null check (status in ('RUNNING', 'SUCCEEDED', 'FAILED', 'SKIPPED')),
    triggered_by  varchar(100)  not null,
    started_at    timestamptz   not null default now(),
    finished_at   timestamptz,
    nodes_written integer,
    edges_written integer,
    nodes_removed integer,
    edges_removed integer,
    error_message varchar(2000)
);
create index ix_graph_sync_started on bi_graph_sync (started_at desc);

-- ---- failed objects (META-15) ------------------------------------------------------------------------------------

alter table bi_scan_job drop constraint bi_scan_job_scan_type_check;
alter table bi_scan_job add constraint bi_scan_job_scan_type_check check (scan_type in ('FULL', 'INCREMENTAL', 'RETRY'));

-- Objects a scan (or a step after it) could list but not read completely. Resolved when a later scan reads them.
create table bi_scan_failed_object (
    id                bigint generated always as identity primary key,
    source_id         varchar(60)   not null,
    canonical_id      varchar(900)  not null,
    object_type       varchar(20)   not null check (object_type in ('SCHEMA', 'TABLE', 'VIEW')),
    schema_name       varchar(200)  not null,
    object_name       varchar(200),
    stage             varchar(30)   not null
        check (stage in ('SCHEMA_ACCESS', 'PRIVILEGES', 'VIEW_DEFINITION', 'COLUMNS', 'VIEW_LINEAGE')),
    reason            varchar(1000) not null,
    status            varchar(20)   not null default 'FAILED' check (status in ('FAILED', 'RESOLVED')),
    attempts          integer       not null default 1,
    first_failed_scan bigint references bi_scan_job (id),
    last_failed_scan  bigint references bi_scan_job (id),
    first_failed_at   timestamptz   not null default now(),
    last_failed_at    timestamptz   not null default now(),
    resolved_scan     bigint references bi_scan_job (id),
    resolved_at       timestamptz,
    unique (canonical_id, stage)
);
create index ix_scan_failed_object_source on bi_scan_failed_object (source_id, status);

-- ---- column profiling ------------------------------------------------------------------------------------------

create table bi_profile_job (
    id              bigint generated always as identity primary key,
    source_id       varchar(60)   not null,
    schema_id       bigint references bi_schema (id),
    table_id        bigint references bi_table (id),
    status          varchar(20)   not null check (status in ('RUNNING', 'SUCCEEDED', 'FAILED')),
    triggered_by    varchar(100)  not null,
    total_tables    integer       not null default 0,
    processed       integer       not null default 0,
    failed          integer       not null default 0,
    started_at      timestamptz   not null default now(),
    finished_at     timestamptz,
    last_error      varchar(1000),
    check ((schema_id is null) <> (table_id is null))
);
-- One profiling job per connection at a time.
create unique index ux_profile_job_running on bi_profile_job (source_id) where status = 'RUNNING';
create index ix_profile_job_started on bi_profile_job (started_at desc);

create table bi_table_profile (
    table_id      bigint        primary key references bi_table (id),
    job_id        bigint        references bi_profile_job (id),
    sample_rows   bigint        not null,
    sampled       boolean       not null,
    row_estimate  bigint,
    columns_total integer       not null,
    columns_profiled integer    not null,
    profiled_at   timestamptz   not null default now(),
    millis        bigint        not null
);

create table bi_column_profile (
    table_id          bigint        not null references bi_table (id),
    column_name       varchar(200)  not null,
    data_type         varchar(200)  not null,
    null_count        bigint        not null,
    null_pct          numeric(6, 3) not null,
    distinct_count    bigint,
    distinct_estimate bigint,
    min_value         varchar(200),
    max_value         varchar(200),
    -- [{value, count}] for low-cardinality text columns without a HIDE or MASK column policy.
    top_values        jsonb,
    -- Why min/max or top values are missing (POLICY, HIGH_CARDINALITY, UNSUPPORTED_TYPE, NOT_ORDERABLE).
    notes             text[]        not null default '{}',
    profiled_at       timestamptz   not null default now(),
    primary key (table_id, column_name)
);
