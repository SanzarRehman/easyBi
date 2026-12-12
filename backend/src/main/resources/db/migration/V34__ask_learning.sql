-- Learning from use: what users thought of Ask's answers, and verified examples (a question with the answer a
-- steward confirmed or corrected) that Ask shows the model for similar questions.

-- A verified example. The answer is the stored Ask answer shape (datasetId or proposedDataset, query, title,
-- explanation). tables and columns are what the answer reads, so an example is offered only to callers who may read
-- all of it (no hidden or masked column). words is the question's normalized keywords; the embedding (of the
-- question, on the metadata channel) is optional and only compared with question vectors of the same model.
create table ask_example (
    id              bigserial primary key,
    workspace_id    bigint        not null references workspace (id) on delete cascade,
    question        varchar(1000) not null,
    words           text          not null,
    answer          jsonb         not null,
    dataset_id      bigint        references bi_dataset (id) on delete set null,
    table_ids       bigint[]      not null,
    columns         jsonb         not null,
    has_filter_values boolean     not null default false,
    note            varchar(1000),
    source          varchar(20)   not null check (source in ('FEEDBACK', 'MANUAL')),
    status          varchar(20)   not null default 'ACTIVE' check (status in ('ACTIVE', 'RETIRED')),
    embedding_model varchar(200),
    embedding       real[],
    used_count      int           not null default 0,
    last_used_at    timestamptz,
    created_by      varchar(200)  not null,
    created_at      timestamptz   not null default now(),
    updated_by      varchar(200)  not null,
    updated_at      timestamptz   not null default now()
);
create index ix_ask_example_status on ask_example (status, workspace_id);

-- A user's rating of one Ask answer in their conversation. question and answer are copied, so the feedback outlives
-- the conversation (conversations expire); message_id is then null.
create table ask_feedback (
    id              bigserial primary key,
    message_id      bigint        references conversation_message (id) on delete set null,
    conversation_id bigint        references conversation (id) on delete set null,
    user_id         bigint        not null references app_user (id) on delete cascade,
    workspace_id    bigint        not null references workspace (id) on delete cascade,
    rating          varchar(10)   not null check (rating in ('UP', 'DOWN')),
    reason          varchar(30)   check (reason in ('WRONG_DATA', 'WRONG_JOIN', 'WRONG_FILTER', 'WRONG_CALCULATION',
                                                    'WRONG_CHART', 'UNCLEAR', 'OTHER')),
    comment         varchar(1000),
    question        varchar(1000) not null,
    answer          jsonb         not null,
    status          varchar(20)   not null default 'NEW' check (status in ('NEW', 'REVIEWED')),
    example_id      bigint        references ask_example (id) on delete set null,
    review_note     varchar(1000),
    reviewed_by     varchar(200),
    reviewed_at     timestamptz,
    created_at      timestamptz   not null default now(),
    updated_at      timestamptz   not null default now()
);
create unique index ux_ask_feedback_message on ask_feedback (message_id, user_id) where message_id is not null;
create index ix_ask_feedback_status on ask_feedback (status, rating, created_at desc);
