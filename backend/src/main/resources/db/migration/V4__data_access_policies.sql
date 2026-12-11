-- Configurable row-level and column-level security (IAM-07, IAM-08).
--
-- An administrator names the user attributes that decide access (for example "region" or "branch") and says where
-- each one comes from: a claim in the user's Keycloak token, or values assigned in EasyBi. Row policies then tie a
-- table column to an attribute: a user sees a row only when the column's value is one of their attribute values.
-- Column policies hide or mask sensitive columns. Policies reference tables by canonical id, so they survive
-- re-scans.

create table security_attribute (
    id           bigint generated always as identity primary key,
    name         varchar(60)  not null unique check (name ~ '^[a-z][a-z0-9_]{0,59}$'),
    description  varchar(500),
    source_type  varchar(20)  not null check (source_type in ('CLAIM', 'MANUAL')),
    -- CLAIM: dotted path into the ID-token claims, e.g. "branch", "groups", "address.region".
    claim_path   varchar(200),
    -- CLAIM: keep only values starting with this prefix and strip it, e.g. "/regions/" turns the group
    -- "/regions/NORTH" into "NORTH" and ignores every other group.
    value_prefix varchar(200),
    created_by   varchar(100) not null,
    created_at   timestamptz  not null default now(),
    updated_at   timestamptz  not null default now(),
    check (source_type = 'MANUAL' or claim_path is not null)
);

create table user_attribute_value (
    user_id      bigint       not null references app_user (id) on delete cascade,
    attribute_id bigint       not null references security_attribute (id) on delete cascade,
    value        varchar(500) not null,
    primary key (user_id, attribute_id, value)
);

create table row_policy (
    id                 bigint generated always as identity primary key,
    table_canonical_id varchar(700) not null references bi_table (canonical_id),
    column_name        varchar(200) not null,
    attribute_id       bigint       not null references security_attribute (id),
    -- Roles that see every row of the table despite this policy.
    exempt_roles       text[]       not null default '{}',
    enabled            boolean      not null default true,
    description        varchar(500),
    created_by         varchar(100) not null,
    created_at         timestamptz  not null default now(),
    updated_at         timestamptz  not null default now(),
    unique (table_canonical_id, column_name, attribute_id)
);
create index ix_row_policy_table on row_policy (table_canonical_id) where enabled;

create table column_policy (
    id                 bigint generated always as identity primary key,
    table_canonical_id varchar(700) not null references bi_table (canonical_id),
    column_name        varchar(200) not null,
    action             varchar(20)  not null check (action in ('HIDE', 'MASK_FULL', 'MASK_LAST4')),
    exempt_roles       text[]       not null default '{}',
    enabled            boolean      not null default true,
    description        varchar(500),
    created_by         varchar(100) not null,
    created_at         timestamptz  not null default now(),
    updated_at         timestamptz  not null default now(),
    unique (table_canonical_id, column_name)
);
create index ix_column_policy_table on column_policy (table_canonical_id) where enabled;
