-- Knowledge preparation, joins: data checks of suggested joins, and the join path stewards prefer.

-- One run of the join check of a schema: scores suggested joins by how many of their values match, and suggests
-- joins found only in the data (single-column, against keys). Only one run per schema at a time.
create table knowledge_join_check (
    id           bigint generated always as identity primary key,
    schema_id    bigint        not null references bi_schema (id) on delete cascade,
    status       varchar(20)   not null default 'RUNNING' check (status in ('RUNNING', 'SUCCEEDED', 'FAILED')),
    scored       int           not null default 0,
    checked      int           not null default 0,
    added        int           not null default 0,
    failed       int           not null default 0,
    last_error   varchar(1000),
    triggered_by varchar(200)  not null,
    started_at   timestamptz   not null default now(),
    finished_at  timestamptz
);
create unique index ux_knowledge_join_check_running on knowledge_join_check (schema_id) where status = 'RUNNING';
create index ix_knowledge_join_check_schema on knowledge_join_check (schema_id, id desc);

-- Where two tables join in several equally short verified ways, the one Ask uses without asking. The path is the
-- set of its relationship ids; table_a < table_b are its two ends.
create table knowledge_join_preference (
    id               bigint generated always as identity primary key,
    table_a          bigint        not null references bi_table (id) on delete cascade,
    table_b          bigint        not null references bi_table (id) on delete cascade,
    relationship_ids bigint[]      not null check (cardinality(relationship_ids) > 0),
    description      varchar(2000) not null,
    note             varchar(1000),
    created_by       varchar(200)  not null,
    created_at       timestamptz   not null default now(),
    check (table_a < table_b),
    unique (table_a, table_b)
);
