-- Hybrid retrieval and the Ask accuracy eval harness (wave 7b).
--
-- Embeddings: one vector per searchable object (catalog table, catalog column, approved glossary term, dataset,
-- dataset field) and embedding model. The vector type comes from the pgvector extension, installed here when the
-- database server offers it. Without pgvector the table has no embedding column and retrieval stays keyword-only.
-- content_hash is a SHA-256 of the embedded text: an object is embedded again only when its text changes.
-- Vector indexes (HNSW or IVFFlat, per dimension) are created by the application, because the dimension comes from
-- the configured model.

do $$
begin
    if exists (select 1 from pg_available_extensions where name = 'vector') then
        begin
            create extension if not exists vector;
        exception when insufficient_privilege then
            raise notice 'pgvector is available but this account may not install it; retrieval stays keyword-only';
        end;
    end if;
end
$$;

create table ai_embedding (
    id           bigint generated always as identity primary key,
    -- TABLE:<id>, COLUMN:<id>, GLOSSARY_TERM:<id>, DATASET:<id>, DATASET_FIELD:<dataset id>:<field name>
    object_key   varchar(120)  not null,
    object_type  varchar(20)   not null check (object_type in ('TABLE', 'COLUMN', 'GLOSSARY_TERM', 'DATASET',
                                                                'DATASET_FIELD')),
    -- What a hit points to: the catalog table (tables and columns), the term, or the dataset.
    table_id     bigint references bi_table (id) on delete cascade,
    term_id      bigint references glossary_term (id) on delete cascade,
    dataset_id   bigint references bi_dataset (id) on delete cascade,
    model        varchar(200)  not null,
    dimension    integer       not null check (dimension between 1 and 16000),
    content_hash varchar(64)   not null,
    embedded_at  timestamptz   not null default now(),
    unique (object_key, model)
);
create index ix_ai_embedding_model on ai_embedding (model, dimension, object_type);
create index ix_ai_embedding_table on ai_embedding (table_id) where table_id is not null;

do $$
begin
    if exists (select 1 from pg_extension where extname = 'vector') then
        execute 'alter table ai_embedding add column embedding vector not null';
    end if;
end
$$;

-- Background (re-)embedding. One job runs at a time, across instances.
create table ai_embedding_job (
    id                   bigint generated always as identity primary key,
    status               varchar(20)  not null check (status in ('RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    model                varchar(200) not null,
    full_rebuild         boolean      not null default false,
    triggered_by         varchar(100) not null,
    triggered_by_user_id bigint references app_user (id) on delete set null,
    total                integer      not null default 0,
    processed            integer      not null default 0,
    embedded             integer      not null default 0,
    unchanged            integer      not null default 0,
    removed              integer      not null default 0,
    failed               integer      not null default 0,
    requests             integer      not null default 0,
    dimension            integer,
    cancel_requested     boolean      not null default false,
    started_at           timestamptz  not null default now(),
    finished_at          timestamptz,
    last_error           varchar(1000)
);
create unique index ux_ai_embedding_job_running on ai_embedding_job ((true)) where status = 'RUNNING';
create index ix_ai_embedding_job_started on ai_embedding_job (started_at desc);

-- Eval runs: a gold set of questions asked through Ask, scored per question. Each run records the model, the
-- prompt version and the retrieval configuration, so runs can be compared.
create table ai_eval_run (
    id                   bigint generated always as identity primary key,
    gold_set_id          varchar(100) not null,
    gold_set_version     integer      not null,
    status               varchar(20)  not null check (status in ('RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    workspace_id         bigint references workspace (id) on delete set null,
    triggered_by         varchar(100) not null,
    triggered_by_user_id bigint references app_user (id) on delete set null,
    provider             varchar(40),
    model                varchar(200),
    embedding_model      varchar(200),
    prompt_version       varchar(40)  not null,
    options              jsonb        not null default '{}',
    retrieval_config     jsonb        not null default '{}',
    total                integer      not null default 0,
    processed            integer      not null default 0,
    metrics              jsonb,
    cancel_requested     boolean      not null default false,
    started_at           timestamptz  not null default now(),
    finished_at          timestamptz,
    last_error           varchar(1000)
);
create index ix_ai_eval_run_started on ai_eval_run (started_at desc);
create unique index ux_ai_eval_run_running on ai_eval_run ((true)) where status = 'RUNNING';

create table ai_eval_result (
    id               bigint generated always as identity primary key,
    run_id           bigint        not null references ai_eval_run (id) on delete cascade,
    ordinal          integer       not null,
    question_id      varchar(40)   not null,
    question         varchar(1000) not null,
    difficulty       varchar(20)   not null,
    categories       jsonb         not null default '[]',
    -- ANSWERED, CLARIFICATION, NO_ANSWER or ERROR
    outcome          varchar(20)   not null,
    retrieved_tables jsonb         not null default '[]',
    recall_at_k      numeric(5, 4),
    table_recall     numeric(5, 4),
    definition_score numeric(5, 4),
    exact_match      boolean       not null default false,
    executed         boolean       not null default false,
    execution_ok     boolean,
    result_match     boolean,
    repair_rounds    integer,
    millis           bigint,
    components       jsonb         not null default '{}',
    draft            jsonb,
    error            varchar(1000),
    unique (run_id, ordinal)
);
