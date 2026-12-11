-- Execution history of governed queries (section 4.16, 8.1 step 11). Holds a hash of the query definition, never
-- the filter values or the user's row-policy values.

create table bi_query_history (
    id              bigint generated always as identity primary key,
    executed_at     timestamptz  not null default now(),
    user_id         bigint references app_user (id) on delete set null,
    username        varchar(100) not null,
    dataset_id      bigint references bi_dataset (id) on delete set null,
    report_id       bigint references bi_report (id) on delete set null,
    dashboard_id    bigint references bi_dashboard (id) on delete set null,
    definition_hash varchar(64)  not null,
    status          varchar(20)  not null check (status in ('SUCCESS', 'NO_ROWS', 'DENIED', 'FAILED')),
    row_count       integer,
    elapsed_millis  bigint,
    error_message   varchar(1000)
);
create index ix_query_history_user on bi_query_history (user_id, executed_at desc);
create index ix_query_history_dataset on bi_query_history (dataset_id, executed_at desc);
