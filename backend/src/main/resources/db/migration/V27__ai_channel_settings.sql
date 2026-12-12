-- AI channel settings saved by a platform administrator in the app. One row per channel; every column is an
-- override, and NULL means "use the environment value" (easybi.ai.* / easybi.ai.metadata.*), so a server without a
-- row behaves exactly as its deploy/.env says. The API key is encrypted with EASYBI_SECRET_KEY (AES-GCM, bound to
-- the channel) and never returned by any API.
create table ai_channel_setting (
    channel               varchar(20)  primary key check (channel in ('INTERACTIVE', 'METADATA')),
    -- ON, OFF, or (metadata only) SHARED: use the interactive channel's settings.
    enabled               varchar(10)  check (enabled in ('ON', 'OFF', 'SHARED')),
    provider              varchar(30),
    base_url              varchar(500),
    -- NULL: the environment key; STORED: api_key_secret; NONE: no key at all.
    api_key_mode          varchar(10)  check (api_key_mode in ('STORED', 'NONE')),
    api_key_secret        text,
    api_key_key_id        varchar(32),
    model                 varchar(200),
    embedding_model       varchar(200),
    timeout_seconds       int,
    max_output_tokens     int,
    temperature           varchar(20),
    token_limit_param     varchar(30),
    response_format       varchar(30),
    rate_limit_per_minute int,
    gemini_api_version    varchar(30),
    gemini_api_revision   varchar(60),
    gemini_thinking_level varchar(20),
    updated_by            varchar(200) not null,
    updated_at            timestamptz  not null default now(),
    check (enabled is distinct from 'SHARED' or channel = 'METADATA'),
    check ((api_key_mode is not distinct from 'STORED') = (api_key_secret is not null))
);
