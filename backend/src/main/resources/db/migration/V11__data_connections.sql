-- Data source connections: many sources instead of the one configured by properties.
--
-- A connection's key is the first segment of every canonical id of its catalog objects (key/schema/table[/column]),
-- the same value bi_schema.source_id and bi_scan_job.source_id hold. Keys never change. The source configured by
-- easybi.source.* is registered on startup as a connection with origin PROPERTIES and the same key, so everything
-- built on it keeps working.
--
-- config holds only non-secret settings. secrets holds the secret settings (passwords, tokens) as one AES-256-GCM
-- encrypted JSON object, base64 of iv || ciphertext, with the id of the key that encrypted it (for rotation).

create table data_connection (
    id             bigint generated always as identity primary key,
    key            varchar(60)   not null unique check (key ~ '^[a-z0-9][a-z0-9_-]{0,59}$'),
    name           varchar(120)  not null,
    type           varchar(40)   not null,
    status         varchar(20)   not null default 'ACTIVE' check (status in ('ACTIVE', 'DISABLED', 'ERROR')),
    origin         varchar(20)   not null default 'API' check (origin in ('API', 'PROPERTIES')),
    config         jsonb         not null default '{}',
    secrets        text,
    secret_key_id  varchar(32),
    created_by     varchar(100)  not null,
    created_at     timestamptz   not null default now(),
    updated_by     varchar(100)  not null,
    updated_at     timestamptz   not null default now(),
    last_tested_at timestamptz,
    last_test_ok   boolean,
    last_error     varchar(1000),
    check ((secrets is null) = (secret_key_id is null))
);
create unique index ux_data_connection_name on data_connection (lower(name));

-- Tables of imported connections (CSV, Excel, REST API), loaded into schema conn_<key> of the managed data store.
create table data_import_table (
    id                 bigint generated always as identity primary key,
    connection_id      bigint        not null references data_connection (id) on delete cascade,
    table_name         varchar(63)   not null check (table_name ~ '^[a-z][a-z0-9_]{0,62}$'),
    source_kind        varchar(20)   not null check (source_kind in ('CSV', 'EXCEL', 'REST_API')),
    -- Original file name, or the request path of an API table.
    source_name        varchar(300),
    -- Parse options (files) or the request (APIs), as validated settings. Never secrets.
    options            jsonb         not null default '{}',
    -- [{sourceName, name, type, format}] as imported.
    columns            jsonb         not null default '[]',
    row_count          bigint,
    owner_id           bigint references app_user (id) on delete set null,
    schedule_frequency varchar(10)   not null default 'MANUAL'
        check (schedule_frequency in ('MANUAL', 'HOURLY', 'DAILY', 'WEEKLY')),
    schedule_time      varchar(5),
    schedule_day       varchar(10),
    next_run_at        timestamptz,
    last_refresh_at    timestamptz,
    last_status        varchar(20),
    last_error         varchar(2000),
    created_at         timestamptz   not null default now(),
    updated_at         timestamptz   not null default now(),
    unique (connection_id, table_name)
);
create index ix_import_table_due on data_import_table (next_run_at) where schedule_frequency <> 'MANUAL';

-- Every load of an imported table: uploads, manual and scheduled refreshes.
create table data_import_run (
    id            bigint generated always as identity primary key,
    connection_id bigint        not null references data_connection (id) on delete cascade,
    table_name    varchar(63)   not null,
    run_trigger   varchar(20)   not null check (run_trigger in ('UPLOAD', 'MANUAL', 'SCHEDULED')),
    status        varchar(20)   not null check (status in ('RUNNING', 'SUCCEEDED', 'FAILED')),
    rows_loaded   bigint,
    millis        bigint,
    error         varchar(2000),
    started_by    varchar(100)  not null,
    started_at    timestamptz   not null default now(),
    finished_at   timestamptz
);
create index ix_import_run_connection on data_import_run (connection_id, id desc);
-- At most one load of a table at a time.
create unique index ux_import_run_running on data_import_run (connection_id, table_name) where status = 'RUNNING';

-- Feed items for failed scheduled refreshes.
alter table feed_item drop constraint feed_item_type_check;
alter table feed_item add constraint feed_item_type_check check (type in ('METRIC_CHANGE', 'METRIC_RECORD',
    'ROUTINE_ALERT', 'ROUTINE_DIGEST', 'DAILY_BRIEFING', 'DATA_REFRESH_FAILED'));
