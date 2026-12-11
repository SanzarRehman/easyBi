-- AI descriptions of tables and columns (AI-META-01..03). Suggestions are kept apart from database comments and
-- carry their own review status: NONE (never described), SUGGESTED (unreviewed AI text), APPROVED (reviewed,
-- possibly edited, by a data administrator) or REJECTED (text discarded; not suggested again by background jobs).

alter table bi_column
    add column ai_status varchar(20) not null default 'NONE'
        check (ai_status in ('NONE', 'SUGGESTED', 'APPROVED', 'REJECTED'));
update bi_column set ai_status = 'SUGGESTED' where ai_description is not null;
update bi_table set ai_status = 'SUGGESTED' where ai_description is not null and ai_status = 'NONE';

alter table bi_table
    add column ai_model        varchar(200),
    add column ai_generated_at timestamptz,
    add column ai_reviewed_by  varchar(100),
    add column ai_reviewed_at  timestamptz;

-- Background generation over a schema or the whole catalog. Only one job runs at a time (any instance). A job
-- picks the tables still in status NONE when it starts and skips any that got a description meanwhile, so
-- starting a new job after an interruption simply carries on where the last one stopped.
create table bi_ai_description_job (
    id                   bigint generated always as identity primary key,
    schema_id            bigint       references bi_schema (id),
    only_without_comment boolean      not null default true,
    status               varchar(20)  not null check (status in ('RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    triggered_by         varchar(100) not null,
    triggered_by_user_id bigint       references app_user (id) on delete set null,
    total_tables         integer      not null default 0,
    processed            integer      not null default 0,
    described            integer      not null default 0,
    failed               integer      not null default 0,
    cancel_requested     boolean      not null default false,
    started_at           timestamptz  not null default now(),
    finished_at          timestamptz,
    last_error           varchar(1000)
);
create unique index ux_ai_description_job_running on bi_ai_description_job ((true)) where status = 'RUNNING';
create index ix_ai_description_job_started on bi_ai_description_job (started_at desc);
create index ix_bi_table_ai_status on bi_table (ai_status) where status = 'ACTIVE';
