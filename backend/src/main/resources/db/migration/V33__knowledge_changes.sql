-- Knowledge upkeep: after every scan, what changed in each schema the knowledge covers (new, changed and removed
-- tables, added and removed columns, glossary terms left pointing at removed tables), so stewards can prepare the
-- new parts. knowledge_table_state is the last column list seen per table; the first scan only records it.

create table knowledge_table_state (
    table_id  bigint primary key references bi_table (id) on delete cascade,
    columns   text[]  not null,
    active    boolean not null default true,
    scan_job_id bigint,
    updated_at timestamptz not null default now()
);

create table knowledge_change (
    id               bigserial primary key,
    schema_id        bigint      not null references bi_schema (id) on delete cascade,
    scan_job_id      bigint      not null,
    new_tables       int         not null default 0,
    changed_tables   int         not null default 0,
    removed_tables   int         not null default 0,
    affected_terms   int         not null default 0,
    details          jsonb       not null,
    status           varchar(20) not null default 'OPEN' check (status in ('OPEN', 'HANDLED')),
    description_job_id bigint,
    join_check_id    bigint,
    prepared_by      varchar(200),
    prepared_at      timestamptz,
    handled_by       varchar(200),
    handled_at       timestamptz,
    detected_at      timestamptz not null default now(),
    unique (schema_id, scan_job_id)
);

create index knowledge_change_open on knowledge_change (schema_id) where status = 'OPEN';

alter table feed_item drop constraint feed_item_type_check;
alter table feed_item add constraint feed_item_type_check check (type in ('METRIC_CHANGE', 'METRIC_RECORD',
    'ROUTINE_ALERT', 'ROUTINE_DIGEST', 'DAILY_BRIEFING', 'DATA_REFRESH_FAILED', 'KNOWLEDGE_CHANGE'));
