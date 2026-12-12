-- Knowledge preparation, phase 1: what the AI drafts beyond a description, and budgets for description jobs.
--
-- Tables get a kind (what sort of table it is) and a grain (what one row is). Columns get a role (how the column is
-- used in a question), a unit and the meanings of their code values. All follow the description's review state
-- (ai_status): drafted as SUGGESTED, kept by APPROVED, cleared by REJECTED.

alter table bi_table
    add column ai_kind  varchar(20) check (ai_kind in ('FACT', 'ENTITY', 'LOOKUP', 'BRIDGE', 'HISTORY', 'CONFIG',
                                                       'TECHNICAL', 'OTHER')),
    add column ai_grain varchar(300);

alter table bi_column
    add column ai_role   varchar(20) check (ai_role in ('IDENTIFIER', 'REFERENCE', 'CODE', 'NAME', 'TEXT', 'MEASURE',
                                                        'DATE', 'TIMESTAMP', 'FLAG', 'VERSION', 'TECHNICAL',
                                                        'OTHER')),
    add column ai_unit   varchar(40),
    -- [{"value": "...", "meaning": "..."}], only for values seen in the data
    add column ai_values jsonb,
    add column ai_reviewed_by varchar(100),
    add column ai_reviewed_at timestamptz;

-- Description jobs: redo drafts as well as missing ones, profile before describing, and stop at a token budget.
alter table bi_ai_description_job
    add column mode          varchar(20) not null default 'MISSING' check (mode in ('MISSING', 'REFRESH_DRAFTS')),
    add column profile_first boolean     not null default true,
    add column token_budget  bigint,
    add column tokens_used   bigint      not null default 0;

alter table bi_ai_description_job drop constraint bi_ai_description_job_status_check;
alter table bi_ai_description_job add constraint bi_ai_description_job_status_check
    check (status in ('RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'BUDGET_REACHED'));
