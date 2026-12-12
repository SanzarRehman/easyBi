-- Knowledge preparation, phase 2: what the answering AI may use, per schema. DRAFTS (the default, when there is no
-- row): AI descriptions nobody reviewed yet are used, marked as drafts. APPROVED_ONLY: only database comments and
-- reviewed AI text, kinds, roles and code meanings reach the model; drafts still help search find tables.
create table knowledge_schema_setting (
    schema_id  bigint       primary key references bi_schema (id) on delete cascade,
    ai_use     varchar(20)  not null check (ai_use in ('DRAFTS', 'APPROVED_ONLY')),
    updated_by varchar(100) not null,
    updated_at timestamptz  not null default now()
);
