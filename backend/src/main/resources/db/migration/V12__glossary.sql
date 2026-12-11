-- Business glossary (SEM-01, SEM-02, SEM-03, SEM-12, SEM-13, SEM-14): domains, terms with a review workflow,
-- synonyms, mappings to catalog objects and datasets, and the version history of every term.
--
-- Terms move DRAFT -> IN_REVIEW -> APPROVED -> DEPRECATED. Editing an APPROVED term stores a pending revision
-- (pending_revision); the approved text stays live until the revision is approved. Every saved state of a term is
-- kept in glossary_term_version. Keys are stable, human-readable identifiers for import and export.

create table glossary_domain (
    id          bigint generated always as identity primary key,
    key         varchar(80)   not null unique check (key ~ '^[a-z][a-z0-9_.-]{0,79}$'),
    name        varchar(120)  not null,
    description varchar(2000),
    owner_id    bigint references app_user (id),
    parent_id   bigint references glossary_domain (id),
    created_by  bigint        not null references app_user (id),
    created_at  timestamptz   not null default now(),
    updated_by  bigint        not null references app_user (id),
    updated_at  timestamptz   not null default now(),
    check (parent_id is null or parent_id <> id)
);
-- Names are unique among the sub-domains of one parent (and among top-level domains).
create unique index ux_glossary_domain_name on glossary_domain (coalesce(parent_id, 0), lower(name));

create table glossary_term (
    id               bigint generated always as identity primary key,
    key              varchar(80)   not null unique check (key ~ '^[a-z][a-z0-9_.-]{0,79}$'),
    name             varchar(200)  not null,
    definition       text          not null,
    status           varchar(20)   not null default 'DRAFT'
                         check (status in ('DRAFT', 'IN_REVIEW', 'APPROVED', 'DEPRECATED')),
    domain_id        bigint references glossary_domain (id),
    owner_id         bigint references app_user (id),
    -- Asked-for certification; consumers only treat a term as certified while it is also APPROVED (SEM-14).
    certified        boolean       not null default false,
    version          integer       not null default 1,
    replacement_id   bigint references glossary_term (id) on delete set null,
    -- Edits to an APPROVED term waiting for review: {"name", "definition", "domainId", "ownerId", "certified"}.
    pending_revision jsonb,
    revision_status  varchar(20) check (revision_status in ('DRAFT', 'IN_REVIEW')),
    revision_by      bigint references app_user (id),
    revision_at      timestamptz,
    -- The last review comment (a rejection reason, a deprecation note).
    review_comment   varchar(2000),
    submitted_by     bigint references app_user (id),
    submitted_at     timestamptz,
    created_by       bigint        not null references app_user (id),
    created_at       timestamptz   not null default now(),
    updated_by       bigint        not null references app_user (id),
    updated_at       timestamptz   not null default now(),
    approved_by      bigint references app_user (id),
    approved_at      timestamptz,
    -- Name, key and synonyms as search words, kept by the application.
    search_text      text          not null default '',
    search_vector    tsvector generated always as (to_tsvector('simple', search_text)) stored,
    check ((pending_revision is null) = (revision_status is null)),
    check (replacement_id is null or replacement_id <> id)
);
-- Two live terms never share a name; a deprecated term may be replaced by a new one of the same name.
create unique index ux_glossary_term_name on glossary_term (lower(name)) where status <> 'DEPRECATED';
create index ix_glossary_term_status on glossary_term (status);
create index ix_glossary_term_domain on glossary_term (domain_id);
create index ix_glossary_term_search on glossary_term using gin (search_vector);
create index ix_glossary_term_name_trgm on glossary_term using gin (name gin_trgm_ops);

create table glossary_synonym (
    id         bigint generated always as identity primary key,
    term_id    bigint        not null references glossary_term (id) on delete cascade,
    synonym    varchar(200)  not null,
    created_by bigint        not null references app_user (id),
    created_at timestamptz   not null default now()
);
create unique index ux_glossary_synonym on glossary_synonym (term_id, lower(synonym));
create index ix_glossary_synonym_trgm on glossary_synonym using gin (synonym gin_trgm_ops);

-- What a term means physically. Catalog objects are kept by canonical id (source/schema/table[/column]) as well as
-- the catalog id they had when mapped, so a mapping survives rescans that give a column a new id. Datasets are kept
-- by id, dataset fields by dataset id plus field name. target_key is the canonical id, or dataset:<id>[/<field>].
create table glossary_term_mapping (
    id           bigint generated always as identity primary key,
    term_id      bigint        not null references glossary_term (id) on delete cascade,
    target_type  varchar(20)   not null check (target_type in ('TABLE', 'COLUMN', 'DATASET', 'DATASET_FIELD')),
    target_key   varchar(1000) not null,
    catalog_id   bigint,
    canonical_id varchar(900),
    dataset_id   bigint references bi_dataset (id) on delete cascade,
    field_name   varchar(120),
    created_by   bigint        not null references app_user (id),
    created_at   timestamptz   not null default now(),
    unique (term_id, target_type, target_key),
    check ((target_type in ('TABLE', 'COLUMN')) = (canonical_id is not null)),
    check ((target_type in ('DATASET', 'DATASET_FIELD')) = (dataset_id is not null)),
    check ((target_type = 'DATASET_FIELD') = (field_name is not null))
);
create index ix_glossary_mapping_target on glossary_term_mapping (target_type, target_key);
create index ix_glossary_mapping_dataset on glossary_term_mapping (dataset_id) where dataset_id is not null;

-- Every saved state of a term: the full snapshot (content, synonyms, mappings, pending revision), who saved it,
-- why, and with which change.
create table glossary_term_version (
    id          bigint generated always as identity primary key,
    term_id     bigint        not null references glossary_term (id) on delete cascade,
    version     integer       not null,
    change_type varchar(30)   not null,
    status      varchar(20)   not null,
    snapshot    jsonb         not null,
    comment     varchar(2000),
    author_id   bigint        not null references app_user (id),
    created_at  timestamptz   not null default now(),
    unique (term_id, version)
);
