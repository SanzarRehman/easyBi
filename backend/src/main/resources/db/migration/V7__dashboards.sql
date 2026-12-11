-- Dashboards (DB-01, DB-02, DB-04, DB-08, DB-09; LIFE-01..03, LIFE-07).
--
-- A dashboard version holds a 12-column grid layout of report tiles and text tiles, plus dashboard-level filters
-- that apply to every tile whose dataset has a field of the filter's name. Versioned like reports.

create table bi_dashboard (
    id                   bigint generated always as identity primary key,
    workspace_id         bigint        not null references workspace (id),
    name                 varchar(200)  not null,
    description          varchar(2000),
    created_by           bigint        not null references app_user (id),
    created_at           timestamptz   not null default now(),
    updated_by           bigint        not null references app_user (id),
    updated_at           timestamptz   not null default now(),
    latest_version_id    bigint,
    published_version_id bigint,
    published_by         bigint references app_user (id),
    published_at         timestamptz
);
create unique index ux_dashboard_name on bi_dashboard (workspace_id, lower(name));

create table bi_dashboard_version (
    id           bigint generated always as identity primary key,
    dashboard_id bigint        not null references bi_dashboard (id) on delete cascade,
    version_no   integer       not null,
    name         varchar(200)  not null,
    description  varchar(2000),
    layout       jsonb         not null,
    filters      jsonb         not null default '[]',
    note         varchar(500),
    created_by   bigint        not null references app_user (id),
    created_at   timestamptz   not null default now(),
    unique (dashboard_id, version_no)
);

alter table bi_dashboard add constraint fk_dashboard_latest_version
    foreign key (latest_version_id) references bi_dashboard_version (id);
alter table bi_dashboard add constraint fk_dashboard_published_version
    foreign key (published_version_id) references bi_dashboard_version (id);
