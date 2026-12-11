-- The chat-first home: Spaces (workspace appearance), conversations (Ask history), favorites and recents (Library),
-- followed reports and the Feed, and Routines (scheduled checks). Data rows are never stored here: conversations
-- keep questions and query definitions only, snapshots keep single aggregated numbers of a user's own query.

-- ---- Spaces -------------------------------------------------------------------------------------------------------
-- Colors and icons come from fixed lists checked by the application (WorkspaceService.SpaceColor/SpaceIcon).
alter table workspace
    add column color      varchar(20),
    add column icon       varchar(30),
    add column updated_at timestamptz;

-- ---- Conversations ------------------------------------------------------------------------------------------------
create table conversation (
    id           bigint generated always as identity primary key,
    owner_id     bigint       not null references app_user (id) on delete cascade,
    workspace_id bigint       not null references workspace (id) on delete cascade,
    title        varchar(200) not null,
    -- True once the owner renamed it; the title then no longer follows the first question.
    title_custom boolean      not null default false,
    created_at   timestamptz  not null default now(),
    updated_at   timestamptz  not null default now(),
    archived_at  timestamptz
);
create index ix_conversation_owner on conversation (owner_id, updated_at desc);
create index ix_conversation_updated on conversation (updated_at);

-- A USER message holds the question; the ASSISTANT message after it holds the Ask answer without result rows
-- (query, visual, title, explanation, assumptions, warnings, dataset or proposed dataset), or the error.
create table conversation_message (
    id              bigint generated always as identity primary key,
    conversation_id bigint        not null references conversation (id) on delete cascade,
    role            varchar(20)   not null check (role in ('USER', 'ASSISTANT')),
    question        varchar(1000),
    answer          jsonb,
    status          varchar(20)   not null check (status in ('SUCCESS', 'FAILED')),
    error           varchar(1000),
    created_at      timestamptz   not null default now()
);
create index ix_conversation_message on conversation_message (conversation_id, id);

-- ---- Library: favorites and recently viewed items --------------------------------------------------------------
-- Item ids point at dashboards, reports, datasets, conversations or workspaces; rows whose item is gone are ignored
-- by every query and removed by the daily clean-up.
create table user_favorite (
    user_id    bigint      not null references app_user (id) on delete cascade,
    item_type  varchar(20) not null check (item_type in ('DASHBOARD', 'REPORT', 'DATASET', 'CONVERSATION', 'SPACE')),
    item_id    bigint      not null,
    created_at timestamptz not null default now(),
    primary key (user_id, item_type, item_id)
);

create table user_recent_item (
    user_id        bigint      not null references app_user (id) on delete cascade,
    item_type      varchar(20) not null check (item_type in ('DASHBOARD', 'REPORT', 'DATASET')),
    item_id        bigint      not null,
    last_viewed_at timestamptz not null default now(),
    view_count     integer     not null default 1,
    primary key (user_id, item_type, item_id)
);
create index ix_recent_item_user on user_recent_item (user_id, last_viewed_at desc);

-- ---- Followed reports ---------------------------------------------------------------------------------------------
create table report_follow (
    id              bigint generated always as identity primary key,
    user_id         bigint       not null references app_user (id) on delete cascade,
    report_id       bigint       not null references bi_report (id) on delete cascade,
    created_at      timestamptz  not null default now(),
    last_checked_at timestamptz,
    last_error      varchar(500),
    unique (user_id, report_id)
);
create index ix_report_follow_report on report_follow (report_id);

-- One aggregated number per measure and check, for reports without a time grain (compared with the next check).
create table metric_snapshot (
    id        bigint generated always as identity primary key,
    follow_id bigint       not null references report_follow (id) on delete cascade,
    measure   varchar(200) not null,
    value     numeric      not null,
    taken_at  timestamptz  not null
);
create index ix_metric_snapshot on metric_snapshot (follow_id, measure, taken_at desc);

-- ---- Routines -----------------------------------------------------------------------------------------------------
create table routine (
    id                   bigint generated always as identity primary key,
    owner_id             bigint       not null references app_user (id) on delete cascade,
    report_id            bigint       not null references bi_report (id) on delete cascade,
    name                 varchar(120) not null,
    frequency            varchar(10)  not null check (frequency in ('HOURLY', 'DAILY', 'WEEKLY')),
    -- HOURLY uses only the minute.
    run_at               time         not null,
    day_of_week          varchar(10) check (day_of_week in ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY',
                                                            'SATURDAY', 'SUNDAY')),
    timezone             varchar(64)  not null,
    condition_measure    varchar(200),
    condition_operator   varchar(20) check (condition_operator in ('GT', 'GTE', 'LT', 'LTE', 'CHANGE_PCT_GT',
                                                                   'CHANGE_PCT_LT')),
    condition_threshold  numeric,
    enabled              boolean      not null default true,
    next_run_at          timestamptz,
    last_run_at          timestamptz,
    last_status          varchar(20),
    -- The condition measure's value at the last successful run, for CHANGE_PCT conditions.
    last_value           numeric,
    consecutive_failures integer      not null default 0,
    created_at           timestamptz  not null default now(),
    updated_at           timestamptz  not null default now(),
    check ((condition_measure is null) = (condition_operator is null)),
    check ((condition_operator is null) = (condition_threshold is null)),
    check (frequency <> 'WEEKLY' or day_of_week is not null)
);
create index ix_routine_owner on routine (owner_id);
create index ix_routine_report on routine (report_id);
-- The scheduler claims due routines with FOR UPDATE SKIP LOCKED, so several instances never run one twice.
create index ix_routine_due on routine (next_run_at) where enabled;

create table routine_run (
    id            bigint generated always as identity primary key,
    routine_id    bigint      not null references routine (id) on delete cascade,
    run_trigger   varchar(20) not null check (run_trigger in ('SCHEDULED', 'MANUAL')),
    started_at    timestamptz not null,
    status        varchar(20) not null check (status in ('SUCCESS', 'FAILED')),
    row_count     integer,
    millis        bigint,
    condition_met boolean,
    value         numeric,
    error         varchar(1000)
);
create index ix_routine_run on routine_run (routine_id, id desc);

-- ---- Feed ---------------------------------------------------------------------------------------------------------
create table feed_item (
    id           bigint generated always as identity primary key,
    user_id      bigint        not null references app_user (id) on delete cascade,
    type         varchar(30)   not null check (type in ('METRIC_CHANGE', 'METRIC_RECORD', 'ROUTINE_ALERT',
                                                         'ROUTINE_DIGEST', 'DAILY_BRIEFING')),
    title        varchar(300)  not null,
    body         varchar(4000),
    severity     varchar(20)   not null check (severity in ('INFO', 'GOOD', 'WARNING', 'CRITICAL')),
    report_id    bigint references bi_report (id) on delete set null,
    dashboard_id bigint references bi_dashboard (id) on delete set null,
    routine_id   bigint references routine (id) on delete set null,
    -- {label, current, previous, changePct, period}: numbers from the user's own query result only.
    metric       jsonb,
    ai_generated boolean       not null default false,
    -- Same report + measure + period (or routine run, or briefing day) gives one item.
    dedupe_key   varchar(300),
    created_at   timestamptz   not null,
    read_at      timestamptz
);
create unique index ux_feed_item_dedupe on feed_item (user_id, dedupe_key) where dedupe_key is not null;
create index ix_feed_item_user on feed_item (user_id, id desc);
create index ix_feed_item_unread on feed_item (user_id) where read_at is null;
create index ix_feed_item_created on feed_item (created_at);
