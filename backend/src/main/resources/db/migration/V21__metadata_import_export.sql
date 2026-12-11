-- Metadata import and export (wave 6): stable keys for workspaces, datasets, reports and dashboards, and the history
-- of metadata imports with their plans.
--
-- Keys are human-readable, unique and never change: [a-z][a-z0-9_.-]{0,79}. A workspace's key comes from its name;
-- a dataset's, report's or dashboard's from its workspace key and its own name ("sales.orders"). Existing rows are
-- backfilled in id order; new rows get a key from a trigger when none is given, so code that inserts without a key
-- keeps working. Bundle imports set the key they carry.

-- ---- key derivation ---------------------------------------------------------------------------------------------

-- "Net Revenue (EUR)" -> "net_revenue_eur"; never empty, always starts with a letter, at most max_length characters.
create function easybi_slug(name text, max_length integer) returns text
    language plpgsql immutable as
$$
declare
    s text := lower(coalesce(name, ''));
begin
    s := translate(s, 'àáâãäåçèéêëìíîïñòóôõöøùúûüýÿ', 'aaaaaaceeeeiiiinoooooouuuuyy');
    s := regexp_replace(s, '[^a-z0-9]+', '_', 'g');
    s := regexp_replace(s, '^_+|_+$', '', 'g');
    if s = '' or s !~ '^[a-z]' then
        s := 'x_' || s;
    end if;
    s := left(s, max_length);
    return regexp_replace(s, '_+$', '');
end;
$$;

-- The first free key "<base>", "<base>_2", "<base>_3", ... in the key column of the given table.
create function easybi_free_key(table_name text, base text) returns text
    language plpgsql as
$$
declare
    candidate text := left(base, 80);
    n integer := 1;
    taken boolean;
begin
    loop
        execute format('select exists (select 1 from %I where key = $1)', table_name) into taken using candidate;
        exit when not taken;
        n := n + 1;
        candidate := left(base, 80 - length('_' || n)) || '_' || n;
    end loop;
    return candidate;
end;
$$;

-- ---- keys -------------------------------------------------------------------------------------------------------

alter table workspace add column key varchar(80);
alter table bi_dataset add column key varchar(80);
alter table bi_report add column key varchar(80);
alter table bi_dashboard add column key varchar(80);

do
$$
declare
    r record;
begin
    for r in select id, name from workspace order by id loop
        update workspace set key = easybi_free_key('workspace', easybi_slug(r.name, 40)) where id = r.id;
    end loop;
    for r in select d.id, d.name, w.key as ws from bi_dataset d join workspace w on w.id = d.workspace_id
             order by d.id loop
        update bi_dataset set key = easybi_free_key('bi_dataset', r.ws || '.' || easybi_slug(r.name, 38))
        where id = r.id;
    end loop;
    for r in select d.id, d.name, w.key as ws from bi_report d join workspace w on w.id = d.workspace_id
             order by d.id loop
        update bi_report set key = easybi_free_key('bi_report', r.ws || '.' || easybi_slug(r.name, 38))
        where id = r.id;
    end loop;
    for r in select d.id, d.name, w.key as ws from bi_dashboard d join workspace w on w.id = d.workspace_id
             order by d.id loop
        update bi_dashboard set key = easybi_free_key('bi_dashboard', r.ws || '.' || easybi_slug(r.name, 38))
        where id = r.id;
    end loop;
end;
$$;

alter table workspace alter column key set not null;
alter table bi_dataset alter column key set not null;
alter table bi_report alter column key set not null;
alter table bi_dashboard alter column key set not null;
alter table workspace add constraint ck_workspace_key check (key ~ '^[a-z][a-z0-9_.-]{0,79}$');
alter table bi_dataset add constraint ck_dataset_key check (key ~ '^[a-z][a-z0-9_.-]{0,79}$');
alter table bi_report add constraint ck_report_key check (key ~ '^[a-z][a-z0-9_.-]{0,79}$');
alter table bi_dashboard add constraint ck_dashboard_key check (key ~ '^[a-z][a-z0-9_.-]{0,79}$');
create unique index ux_workspace_key on workspace (key);
create unique index ux_dataset_key on bi_dataset (key);
create unique index ux_report_key on bi_report (key);
create unique index ux_dashboard_key on bi_dashboard (key);

-- New rows without a key get one derived from the name (and the workspace key for content).
create function easybi_fill_key() returns trigger
    language plpgsql as
$$
declare
    ws text;
begin
    if new.key is not null then
        return new;
    end if;
    if tg_table_name = 'workspace' then
        new.key := easybi_free_key('workspace', easybi_slug(new.name, 40));
    else
        select key into ws from workspace where id = new.workspace_id;
        new.key := easybi_free_key(tg_table_name, coalesce(ws, 'ws') || '.' || easybi_slug(new.name, 38));
    end if;
    return new;
end;
$$;

create trigger tr_workspace_key before insert on workspace for each row execute function easybi_fill_key();
create trigger tr_dataset_key before insert on bi_dataset for each row execute function easybi_fill_key();
create trigger tr_report_key before insert on bi_report for each row execute function easybi_fill_key();
create trigger tr_dashboard_key before insert on bi_dashboard for each row execute function easybi_fill_key();

-- ---- import history ---------------------------------------------------------------------------------------------

-- One row per import attempt (dry run or apply). plan holds every row of the file with its action and reason;
-- counts the totals per action. Files themselves are never stored.
create table metadata_import_job (
    id          bigint generated always as identity primary key,
    artifact    varchar(20)   not null check (artifact in ('GLOSSARY', 'CATALOG', 'RELATIONSHIPS', 'BUNDLE')),
    format      varchar(10)   not null check (format in ('XLSX', 'CSV', 'JSON')),
    mode        varchar(10)   not null check (mode in ('DRY_RUN', 'APPLY')),
    status      varchar(20)   not null check (status in ('SUCCEEDED', 'FAILED')),
    applied     boolean       not null default false,
    file_name   varchar(300),
    file_size   bigint        not null,
    file_sha256 varchar(64)   not null,
    options     jsonb         not null default '{}',
    counts      jsonb         not null default '{}',
    plan        jsonb         not null default '[]',
    error       varchar(2000),
    user_id     bigint references app_user (id) on delete set null,
    username    varchar(100)  not null,
    started_at  timestamptz   not null default now(),
    finished_at timestamptz   not null default now()
);
create index ix_metadata_import_job_started on metadata_import_job (started_at desc);
create index ix_metadata_import_job_user on metadata_import_job (user_id, started_at desc);
