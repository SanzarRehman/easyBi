-- One-step save of Ask answers and dashboards built from one request.

-- Datasets created by saving an Ask answer, by the scope they were saved in (a conversation, the side panel, a
-- dashboard build). A later save in the same scope whose proposal has the same join tree and fields reuses the
-- dataset instead of creating a copy.
create table ai_saved_dataset (
    id           bigint generated always as identity primary key,
    scope        varchar(80)  not null,
    user_id      bigint       not null references app_user (id) on delete cascade,
    workspace_id bigint       not null references workspace (id) on delete cascade,
    dataset_id   bigint       not null references bi_dataset (id) on delete cascade,
    created_at   timestamptz  not null default now()
);
create index ix_ai_saved_dataset_scope on ai_saved_dataset (user_id, workspace_id, scope);

-- A dashboard built by the AI from a reviewed plan: the charts are asked one by one, saved as reports, and laid out
-- on a new dashboard.
create table ai_dashboard_build (
    id               bigint generated always as identity primary key,
    workspace_id     bigint        not null references workspace (id) on delete cascade,
    user_id          bigint        not null references app_user (id) on delete cascade,
    triggered_by     varchar(200)  not null,
    status           varchar(20)   not null
                         check (status in ('RUNNING', 'SUCCEEDED', 'PARTIAL', 'FAILED', 'CANCELLED')),
    name             varchar(200)  not null,
    description      varchar(2000),
    request          varchar(2000),
    dashboard_id     bigint        references bi_dashboard (id) on delete set null,
    total            integer       not null,
    processed        integer       not null default 0,
    tokens_used      bigint        not null default 0,
    model_calls      integer       not null default 0,
    token_budget     bigint        not null,
    max_seconds      integer       not null,
    cancel_requested boolean       not null default false,
    stop_reason      varchar(40),
    started_at       timestamptz   not null default now(),
    finished_at      timestamptz,
    last_error       varchar(1000)
);
create index ix_ai_dashboard_build_user on ai_dashboard_build (user_id, id desc);
-- One build at a time per user.
create unique index ux_ai_dashboard_build_running on ai_dashboard_build (user_id) where status = 'RUNNING';

create table ai_dashboard_build_chart (
    build_id      bigint        not null references ai_dashboard_build (id) on delete cascade,
    ordinal       integer       not null,
    question      varchar(1000) not null,
    visual        varchar(20)   not null,
    size          varchar(10)   not null,
    status        varchar(20)   not null
                      check (status in ('QUEUED', 'RUNNING', 'DONE', 'FAILED', 'SKIPPED', 'CANCELLED')),
    reason        varchar(1000),
    title         varchar(200),
    report_id     bigint        references bi_report (id) on delete set null,
    report_name   varchar(200),
    dataset_id    bigint        references bi_dataset (id) on delete set null,
    dataset_name  varchar(200),
    dataset_outcome varchar(20),
    tile_visual   varchar(20),
    tokens        bigint,
    millis        bigint,
    primary key (build_id, ordinal)
);
