-- Knowledge documents: specs, change requests (CR) and policies that describe the data. Their text is kept in
-- chunks (with the page) so every fact the AI proposes can cite where it was read. Facts wait for a steward;
-- approving one applies it (a draft term, a description, a verified join) and records what it created.

create table knowledge_document (
    id             bigserial primary key,
    schema_id      bigint       not null references bi_schema (id) on delete cascade,
    title          varchar(300) not null,
    kind           varchar(20)  not null check (kind in ('CR', 'SPEC', 'POLICY', 'GLOSSARY', 'OTHER')),
    file_name      varchar(300) not null,
    content_type   varchar(20)  not null check (content_type in ('PDF', 'DOCX', 'TEXT')),
    size_bytes     bigint       not null,
    sha256         char(64)     not null,
    pages          int,
    chars          int          not null,
    chunks         int          not null,
    read_status    varchar(20)  not null default 'NEW'
        check (read_status in ('NEW', 'RUNNING', 'DONE', 'FAILED')),
    read_calls     int          not null default 0,
    read_tokens    int          not null default 0,
    read_chunks    int          not null default 0,
    facts_found    int          not null default 0,
    facts_dropped  int          not null default 0,
    read_error     varchar(1000),
    read_by        varchar(200),
    read_started_at  timestamptz,
    read_finished_at timestamptz,
    uploaded_by    varchar(200) not null,
    uploaded_at    timestamptz  not null default now(),
    unique (schema_id, sha256)
);

create table knowledge_document_chunk (
    document_id bigint not null references knowledge_document (id) on delete cascade,
    idx         int    not null,
    page        int,
    text        text   not null,
    primary key (document_id, idx)
);

create table knowledge_document_fact (
    id           bigserial primary key,
    document_id  bigint        not null references knowledge_document (id) on delete cascade,
    kind         varchar(20)   not null check (kind in ('TERM', 'METRIC', 'TABLE', 'COLUMN', 'JOIN', 'CHANGE')),
    status       varchar(20)   not null default 'PENDING' check (status in ('PENDING', 'APPROVED', 'REJECTED')),
    payload      jsonb         not null,
    fact_key     varchar(600)  not null,
    chunk_idx    int           not null,
    page         int,
    quote        varchar(1000) not null,
    table_id     bigint references bi_table (id) on delete set null,
    column_id    bigint references bi_column (id) on delete set null,
    problem      varchar(1000),
    applied_ref  varchar(100),
    decided_by   varchar(200),
    decided_at   timestamptz,
    note         varchar(1000),
    created_at   timestamptz   not null default now(),
    unique (document_id, kind, fact_key)
);

create index knowledge_document_fact_pending on knowledge_document_fact (document_id) where status = 'PENDING';
create index knowledge_document_fact_table on knowledge_document_fact (table_id);
