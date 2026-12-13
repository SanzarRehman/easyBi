-- Email delivery: SMTP settings saved in the app, user email addresses, subscriptions to reports and dashboards,
-- and email recipients of routine alerts.

-- An email address set by an administrator. Users signed in through Keycloak also have the "email" claim of their
-- last sign-in (idp_claims); the address set here wins.
alter table app_user add column email varchar(320);

-- SMTP settings saved by a platform administrator (one row). Every column is an override; NULL means "use the
-- environment value" (easybi.mail.*). The password is encrypted with EASYBI_SECRET_KEY (AES-GCM) and never returned.
create table mail_setting (
    id                  smallint     primary key default 1 check (id = 1),
    host                varchar(255),
    port                int          check (port between 1 and 65535),
    username            varchar(320),
    -- NULL: the environment password; STORED: password_secret; NONE: no password at all.
    password_mode       varchar(10)  check (password_mode in ('STORED', 'NONE')),
    password_secret     text,
    password_key_id     varchar(32),
    from_address        varchar(320),
    tls                 varchar(10)  check (tls in ('NONE', 'STARTTLS', 'SSL')),
    updated_by          varchar(200) not null,
    updated_at          timestamptz  not null default now(),
    check ((password_mode is not distinct from 'STORED') = (password_secret is not null))
);

-- A scheduled email of a report or dashboard to EasyBI users. Each recipient's email is rendered with their own
-- row and column security.
create table subscription (
    id                   bigint generated always as identity primary key,
    owner_id             bigint       not null references app_user (id) on delete cascade,
    item_type            varchar(20)  not null check (item_type in ('REPORT', 'DASHBOARD')),
    report_id            bigint       references bi_report (id) on delete cascade,
    dashboard_id         bigint       references bi_dashboard (id) on delete cascade,
    name                 varchar(200) not null,
    frequency            varchar(20)  not null check (frequency in ('HOURLY', 'DAILY', 'WEEKLY', 'MONTHLY')),
    run_at               time         not null,
    day_of_week          varchar(10),
    day_of_month         smallint     check (day_of_month between 1 and 31),
    timezone             varchar(60)  not null,
    attach_excel         boolean      not null default false,
    enabled              boolean      not null default true,
    next_run_at          timestamptz,
    last_run_at          timestamptz,
    last_status          varchar(20),
    consecutive_failures integer      not null default 0,
    created_at           timestamptz  not null default now(),
    updated_at           timestamptz  not null default now(),
    check ((item_type = 'REPORT') = (report_id is not null)),
    check ((item_type = 'DASHBOARD') = (dashboard_id is not null)),
    check (frequency <> 'WEEKLY' or day_of_week is not null),
    check (frequency <> 'MONTHLY' or day_of_month is not null)
);
create index ix_subscription_owner on subscription (owner_id);
create index ix_subscription_due on subscription (next_run_at) where enabled;

create table subscription_recipient (
    subscription_id bigint      not null references subscription (id) on delete cascade,
    user_id         bigint      not null references app_user (id) on delete cascade,
    added_at        timestamptz not null default now(),
    primary key (subscription_id, user_id)
);
create index ix_subscription_recipient_user on subscription_recipient (user_id);

create table subscription_run (
    id              bigint generated always as identity primary key,
    subscription_id bigint      not null references subscription (id) on delete cascade,
    run_trigger     varchar(20) not null check (run_trigger in ('SCHEDULED', 'MANUAL')),
    started_at      timestamptz not null,
    status          varchar(20) not null check (status in ('SUCCESS', 'PARTIAL', 'FAILED')),
    recipients      integer     not null default 0,
    sent            integer     not null default 0,
    millis          bigint,
    error           varchar(1000),
    -- [{userId, username, status (SENT, SKIPPED, FAILED), reason}]: no addresses, no data.
    deliveries      jsonb
);
create index ix_subscription_run on subscription_run (subscription_id, id desc);

-- Routine alerts by email: recipients evaluated with their own security; last_value per recipient for change
-- conditions.
alter table routine add column email_enabled boolean not null default false;
create table routine_recipient (
    routine_id bigint      not null references routine (id) on delete cascade,
    user_id    bigint      not null references app_user (id) on delete cascade,
    last_value numeric,
    added_at   timestamptz not null default now(),
    primary key (routine_id, user_id)
);
create index ix_routine_recipient_user on routine_recipient (user_id);
alter table routine_run add column emails_sent integer;
alter table routine_run add column email_note varchar(1000);

-- Delivery problems (a failed subscription run, alert recipients who were skipped) reach the owner's feed.
alter table feed_item drop constraint feed_item_type_check;
alter table feed_item add constraint feed_item_type_check check (type in ('METRIC_CHANGE', 'METRIC_RECORD',
    'ROUTINE_ALERT', 'ROUTINE_DIGEST', 'DAILY_BRIEFING', 'DATA_REFRESH_FAILED', 'KNOWLEDGE_CHANGE',
    'DELIVERY_FAILED'));
