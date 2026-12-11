-- Curated datasets: the semantic layer reports are built on (SEM-04..07, DS-05..12).
--
-- A dataset belongs to a workspace and starts from one base source table. Further tables join in as a tree rooted
-- at the base table: every joined table names its parent, the join type, the cardinality as seen from the parent,
-- and whether the join follows a catalog foreign key or was declared by the author. Fields expose columns under
-- business names with a role, default aggregation and format. Column data types are not copied here: they are read
-- from the catalog, so a re-scan that changes a type is picked up without editing the dataset.

create table bi_dataset (
    id            bigint generated always as identity primary key,
    workspace_id  bigint        not null references workspace (id),
    name          varchar(120)  not null,
    description   varchar(2000),
    base_table_id bigint        not null references bi_table (id),
    status        varchar(20)   not null default 'DRAFT' check (status in ('DRAFT', 'PUBLISHED')),
    revision      integer       not null default 1,
    created_by    bigint        not null references app_user (id),
    created_at    timestamptz   not null default now(),
    updated_by    bigint        not null references app_user (id),
    updated_at    timestamptz   not null default now(),
    published_by  bigint references app_user (id),
    published_at  timestamptz
);
create unique index ux_dataset_name on bi_dataset (workspace_id, lower(name));

create table bi_dataset_table (
    dataset_id      bigint       not null references bi_dataset (id) on delete cascade,
    alias           varchar(40)  not null,
    table_id        bigint       not null references bi_table (id),
    ordinal         integer      not null,
    -- Null for the base table; every other table joins to its parent.
    parent_alias    varchar(40),
    join_type       varchar(10) check (join_type in ('INNER', 'LEFT')),
    -- Seen from the parent: MANY_TO_ONE = many parent rows share one row of this table.
    cardinality     varchar(20) check (cardinality in ('MANY_TO_ONE', 'ONE_TO_MANY', 'ONE_TO_ONE')),
    relationship    varchar(20) check (relationship in ('FOREIGN_KEY', 'MANUAL')),
    constraint_name varchar(200),
    parent_columns  text[],
    child_columns   text[],
    primary key (dataset_id, alias),
    check ((parent_alias is null) = (join_type is null)),
    check (parent_alias is null or (cardinality is not null and relationship is not null
                                    and cardinality(parent_columns) > 0
                                    and cardinality(parent_columns) = cardinality(child_columns)))
);
create index ix_dataset_table_table on bi_dataset_table (table_id);

create table bi_dataset_field (
    dataset_id  bigint        not null,
    name        varchar(63)   not null check (name ~ '^[a-z][a-z0-9_]{0,62}$'),
    table_alias varchar(40)   not null,
    column_name varchar(200)  not null,
    ordinal     integer       not null,
    label       varchar(200)  not null,
    description varchar(2000),
    role        varchar(20)   not null check (role in ('DIMENSION', 'MEASURE')),
    aggregation varchar(20)   not null check (aggregation in ('NONE', 'SUM', 'AVG', 'MIN', 'MAX', 'COUNT',
                                                              'COUNT_DISTINCT')),
    format      varchar(20)   not null check (format in ('NUMBER', 'CURRENCY', 'PERCENT', 'DATE', 'TEXT')),
    primary key (dataset_id, name),
    foreign key (dataset_id, table_alias) references bi_dataset_table (dataset_id, alias) on delete cascade
);
