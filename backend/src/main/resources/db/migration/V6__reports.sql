-- Reports (RPT-01..18 core, LIFE-01..03, LIFE-07).
--
-- A report is a structured definition, never saved SQL: a visual spec plus a report query definition against one
-- dataset. Every save creates a new numbered version; publishing points the report at one version. Viewers only
-- ever see the published version; contributors and administrators work on the latest one.

create table bi_report (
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
create unique index ux_report_name on bi_report (workspace_id, lower(name));

create table bi_report_version (
    id          bigint generated always as identity primary key,
    report_id   bigint        not null references bi_report (id) on delete cascade,
    version_no  integer       not null,
    name        varchar(200)  not null,
    description varchar(2000),
    dataset_id  bigint        not null references bi_dataset (id),
    visual      jsonb         not null,
    query       jsonb         not null,
    note        varchar(500),
    created_by  bigint        not null references app_user (id),
    created_at  timestamptz   not null default now(),
    unique (report_id, version_no)
);
create index ix_report_version_dataset on bi_report_version (dataset_id);

alter table bi_report add constraint fk_report_latest_version
    foreign key (latest_version_id) references bi_report_version (id);
alter table bi_report add constraint fk_report_published_version
    foreign key (published_version_id) references bi_report_version (id);
