-- Ask clarifications: when the verified relationships join two tables in several equally short ways, Ask asks the
-- user which one. The question, its options and the verified paths behind them are kept here, so the user's choice
-- refers to a stored clarification by id (never to a path the client sends). A clarification of a conversation
-- lives as long as the conversation; one asked outside a conversation (the side panel) expires with the retention.
create table ask_clarification (
    id              bigint generated always as identity primary key,
    owner_id        bigint        not null references app_user (id) on delete cascade,
    workspace_id    bigint        not null references workspace (id) on delete cascade,
    conversation_id bigint        references conversation (id) on delete cascade,
    -- The question as asked and the dataset it was limited to (if any): a choice asks it again.
    question        varchar(1000) not null,
    dataset_id      bigint,
    prompt          varchar(1000) not null,
    -- The options in words, and per option the relationship ids of its verified path (same order).
    options         jsonb         not null check (jsonb_typeof(options) = 'array'),
    paths           jsonb         not null check (jsonb_typeof(paths) = 'array'),
    -- Paths chosen earlier for the same question (they still apply when it is asked again).
    earlier         jsonb         not null default '[]' check (jsonb_typeof(earlier) = 'array'),
    chosen          int,
    chosen_at       timestamptz,
    created_at      timestamptz   not null default now()
);
create index ix_ask_clarification_owner on ask_clarification (owner_id, id);
create index ix_ask_clarification_conversation on ask_clarification (conversation_id) where conversation_id is not null;
create index ix_ask_clarification_unbound on ask_clarification (created_at) where conversation_id is null;

-- A USER message that answers a clarification: the clarification and the option chosen, in words.
alter table conversation_message
    add column clarification_id bigint references ask_clarification (id) on delete set null,
    add column choice           varchar(1000);
