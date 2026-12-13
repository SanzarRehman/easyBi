-- Sharing one dashboard or report with a person or by an organisation link, and public embed tokens.
-- Each row points at exactly one dashboard or report (deleting the item deletes its shares and tokens);
-- item_type / item_id are derived so queries can treat both kinds alike. Tokens are stored as SHA-256 hashes only.

-- A revocable link: any signed-in user who opens it gets VIEW on the item (an item_share row tied to the link).
-- At most one active link per item.
create table item_share_link (
    id           bigint generated always as identity primary key,
    dashboard_id bigint references bi_dashboard (id) on delete cascade,
    report_id    bigint references bi_report (id) on delete cascade,
    item_type    varchar(20) generated always as
                     (case when dashboard_id is not null then 'DASHBOARD' else 'REPORT' end) stored,
    item_id      bigint generated always as (coalesce(dashboard_id, report_id)) stored,
    token_hash   char(64)     not null unique,
    created_by   bigint       not null references app_user (id) on delete cascade,
    created_at   timestamptz  not null default now(),
    revoked_at   timestamptz,
    revoked_by   bigint references app_user (id) on delete set null,
    check (num_nonnulls(dashboard_id, report_id) = 1)
);
create unique index ux_item_share_link_active on item_share_link (item_type, item_id) where revoked_at is null;

-- One person's access to one item: VIEW (runs the published version) or EDIT (as a contributor, for members of the
-- item's workspace only). link_id is set when the share came from opening a link; revoking the link removes it.
create table item_share (
    id           bigint generated always as identity primary key,
    dashboard_id bigint references bi_dashboard (id) on delete cascade,
    report_id    bigint references bi_report (id) on delete cascade,
    item_type    varchar(20) generated always as
                     (case when dashboard_id is not null then 'DASHBOARD' else 'REPORT' end) stored,
    item_id      bigint generated always as (coalesce(dashboard_id, report_id)) stored,
    user_id      bigint       not null references app_user (id) on delete cascade,
    level        varchar(10)  not null check (level in ('VIEW', 'EDIT')),
    link_id      bigint references item_share_link (id) on delete cascade,
    created_by   bigint       not null references app_user (id) on delete cascade,
    created_at   timestamptz  not null default now(),
    check (num_nonnulls(dashboard_id, report_id) = 1)
);
create unique index ux_item_share_user on item_share (item_type, item_id, user_id);
create index ix_item_share_user on item_share (user_id);

-- "Publish to web": anonymous viewers of one published dashboard or report see the data as the creator would.
-- allowed_origins is a space-separated list of validated origins (empty: any site may frame it).
create table embed_token (
    id              bigint generated always as identity primary key,
    dashboard_id    bigint references bi_dashboard (id) on delete cascade,
    report_id       bigint references bi_report (id) on delete cascade,
    item_type       varchar(20) generated always as
                        (case when dashboard_id is not null then 'DASHBOARD' else 'REPORT' end) stored,
    item_id         bigint generated always as (coalesce(dashboard_id, report_id)) stored,
    token_hash      char(64)      not null unique,
    label           varchar(200),
    allowed_origins varchar(2000) not null default '',
    created_by      bigint        not null references app_user (id) on delete cascade,
    created_at      timestamptz   not null default now(),
    expires_at      timestamptz   not null,
    revoked_at      timestamptz,
    revoked_by      bigint references app_user (id) on delete set null,
    use_count       bigint        not null default 0,
    last_used_at    timestamptz,
    check (num_nonnulls(dashboard_id, report_id) = 1)
);
create index ix_embed_token_item on embed_token (item_type, item_id);
