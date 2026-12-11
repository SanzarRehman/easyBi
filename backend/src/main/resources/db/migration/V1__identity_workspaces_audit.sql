-- Identity, roles, workspaces and audit (IAM-01..06, IAM-10).

create table app_user (
    id            bigint generated always as identity primary key,
    username      varchar(100) not null,
    display_name  varchar(200) not null,
    password_hash varchar(200) not null,
    enabled       boolean      not null default true,
    created_at    timestamptz  not null default now(),
    updated_at    timestamptz  not null default now()
);
create unique index ux_app_user_username on app_user (lower(username));

create table app_user_role (
    user_id bigint      not null references app_user (id) on delete cascade,
    role    varchar(40) not null check (role in ('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD', 'BI_DEVELOPER',
                                                 'ANALYST', 'VIEWER', 'AUDITOR')),
    primary key (user_id, role)
);

create table workspace (
    id          bigint generated always as identity primary key,
    name        varchar(120) not null,
    description varchar(1000),
    created_by  bigint       not null references app_user (id),
    created_at  timestamptz  not null default now(),
    archived_at timestamptz
);
create unique index ux_workspace_name on workspace (lower(name)) where archived_at is null;

create table workspace_member (
    workspace_id bigint      not null references workspace (id) on delete cascade,
    user_id      bigint      not null references app_user (id) on delete cascade,
    role         varchar(20) not null check (role in ('ADMIN', 'CONTRIBUTOR', 'VIEWER')),
    added_at     timestamptz not null default now(),
    primary key (workspace_id, user_id)
);
create index ix_workspace_member_user on workspace_member (user_id);

-- Append-only audit trail. The application never updates or deletes rows here.
create table audit_event (
    id          bigint generated always as identity primary key,
    occurred_at timestamptz  not null default now(),
    actor       varchar(100) not null,
    action      varchar(60)  not null,
    object_type varchar(40),
    object_id   varchar(200),
    outcome     varchar(20)  not null default 'SUCCESS',
    details     jsonb
);
create index ix_audit_event_time on audit_event (occurred_at desc);
create index ix_audit_event_action on audit_event (action, occurred_at desc);
