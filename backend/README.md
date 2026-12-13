# EasyBi backend

Spring Boot 4.2 / Java 25. Build and test with `./mvnw -B verify` (needs Docker for Testcontainers).

## AI assistant

The AI features (table/column descriptions, "ask a question", "explain this result") are **off by default**.
When off, every AI endpoint answers `503 AI assistant is not configured` and `GET /api/ai/status` returns
`{"enabled": false, ...}`.

The assistant has **two channels** (see [Two AI channels](#two-ai-channels)): `easybi.ai.*` is the interactive
channel, `easybi.ai.metadata.*` the metadata channel. Configure them with environment variables (the defaults), or
as a platform administrator in the app under **Admin → AI settings** (see [AI settings in the app](#ai-settings-in-the-app)).
Never put keys in property files or in the repository.
The API key is never logged, never returned by any endpoint and never put in a URL.

### Properties

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `easybi.ai.enabled` | `EASYBI_AI_ENABLED` | `false` | Master switch. When true, invalid settings stop startup with a clear message. |
| `easybi.ai.provider` | `EASYBI_AI_PROVIDER` | `OPENAI_COMPATIBLE` | `OPENAI`, `GEMINI` or `OPENAI_COMPATIBLE`. |
| `easybi.ai.base-url` | `EASYBI_AI_BASE_URL` | per provider | Always overrides the preset. Required for `OPENAI_COMPATIBLE`. |
| `easybi.ai.api-key` | `EASYBI_AI_API_KEY` | none | Required for `OPENAI` and `GEMINI`, optional for `OPENAI_COMPATIBLE`. |
| `easybi.ai.model` | `EASYBI_AI_MODEL` | none | Required. There is no default model. |
| `easybi.ai.embedding-model` | `EASYBI_AI_EMBEDDING_MODEL` | none | Fallback for `easybi.ai.metadata.embedding-model` (embeddings run on the metadata channel; see [Hybrid retrieval](#hybrid-retrieval-and-embeddings)). None in either: Ask is keyword-only. |
| `easybi.ai.timeout-seconds` | `EASYBI_AI_TIMEOUT_SECONDS` | `60` | Per-request timeout. A timeout returns 504. |
| `easybi.ai.max-output-tokens` | `EASYBI_AI_MAX_OUTPUT_TOKENS` | `2048` | Output token limit sent to the provider. |
| `easybi.ai.temperature` | `EASYBI_AI_TEMPERATURE` | per provider | A number 0–2, or `none` to leave it out. |
| `easybi.ai.token-limit-param` | `EASYBI_AI_TOKEN_LIMIT_PARAM` | per provider | `MAX_TOKENS`, `MAX_COMPLETION_TOKENS` or `NONE` (OpenAI-style providers). |
| `easybi.ai.response-format` | `EASYBI_AI_RESPONSE_FORMAT` | per provider | `JSON_OBJECT`, `JSON_SCHEMA` or `NONE`. |
| `easybi.ai.rate-limit-per-minute` | `EASYBI_AI_RATE_LIMIT_PER_MINUTE` | `30` | Interactive requests per user per minute; more returns 429. |
| `easybi.ai.gemini.api-version` | `EASYBI_AI_GEMINI_API_VERSION` | `v1` | Interactions API version path segment (for example `v1beta`). |
| `easybi.ai.gemini.api-revision` | `EASYBI_AI_GEMINI_API_REVISION` | none | Sent as the `Api-Revision` header when set (for example `2026-05-20`). |
| `easybi.ai.gemini.thinking-level` | `EASYBI_AI_GEMINI_THINKING_LEVEL` | none | `minimal`, `low`, `medium`, `high` or `xhigh`; left out when unset. |
| `easybi.ai.metadata.enabled` | `EASYBI_AI_METADATA_ENABLED` | blank | Metadata channel switch. Blank: not configured, metadata features use the interactive channel. `true`: its own provider with the settings below. `false`: metadata features off. |
| `easybi.ai.metadata.provider` | `EASYBI_AI_METADATA_PROVIDER` | `OPENAI_COMPATIBLE` | As `easybi.ai.provider`. |
| `easybi.ai.metadata.base-url` | `EASYBI_AI_METADATA_BASE_URL` | per provider | As `easybi.ai.base-url`. |
| `easybi.ai.metadata.api-key` | `EASYBI_AI_METADATA_API_KEY` | none | As `easybi.ai.api-key`. |
| `easybi.ai.metadata.model` | `EASYBI_AI_METADATA_MODEL` | none | Chat model for descriptions and glossary drafts. Required when enabled. |
| `easybi.ai.metadata.embedding-model` | `EASYBI_AI_METADATA_EMBEDDING_MODEL` | `easybi.ai.embedding-model` | Embedding model for documents and Ask's questions. Applies even while `enabled` is blank. |
| `easybi.ai.metadata.timeout-seconds`, `max-output-tokens`, `temperature`, `token-limit-param`, `response-format`, `gemini.api-version`, `gemini.api-revision`, `gemini.thinking-level` | `EASYBI_AI_METADATA_TIMEOUT_SECONDS`, `..._MAX_OUTPUT_TOKENS`, `..._TEMPERATURE`, `..._TOKEN_LIMIT_PARAM`, `..._RESPONSE_FORMAT`, `..._GEMINI_API_VERSION`, `..._GEMINI_API_REVISION`, `..._GEMINI_THINKING_LEVEL` | per provider | As the `easybi.ai.*` settings of the same name. Blank means the provider default, not the interactive value. |
| `easybi.ai.metadata.rate-limit-per-minute` | `EASYBI_AI_METADATA_RATE_LIMIT_PER_MINUTE` | `easybi.ai.rate-limit-per-minute` | Metadata requests per user per minute (its own counter). |
| `easybi.ai.descriptions.include-sample-values` | `EASYBI_AI_DESCRIPTIONS_SAMPLE_VALUES` | `false` | Send up to 3 short sample values per visible, unmasked column when describing a table, and the profiled values (min, max, top values) of tables without row policies. Without it only value-free statistics (null share, distinct count) are sent, and the AI keeps no code meanings. |
| `easybi.ai.descriptions.job-concurrency` | `EASYBI_AI_DESCRIPTIONS_JOB_CONCURRENCY` | `2` | Tables a background description job describes at the same time (1 to 8). |
| `easybi.ai.descriptions.refresh-search` | `EASYBI_AI_DESCRIPTIONS_REFRESH_SEARCH` | `true` | After a description job, re-embed what changed when an embedding model is set. |
| `easybi.ai.explain.send-result-data` | `EASYBI_AI_EXPLAIN_SEND_RESULT_DATA` | `true` | Send result rows (already secured for the user) when explaining a result. |
| `easybi.ai.explain.max-rows` | `EASYBI_AI_EXPLAIN_MAX_ROWS` | `200` | Rows sent when explaining. |
| `easybi.ai.explain.max-cell-length` | `EASYBI_AI_EXPLAIN_MAX_CELL_LENGTH` | `200` | Characters per cell sent when explaining. |
| `easybi.ai.ask.max-candidate-tables` | `EASYBI_AI_ASK_MAX_TABLES` | `8` | Catalog tables described in full (with columns) when no dataset fits. When search finds more, the model first picks from a compact list. |
| `easybi.ai.ask.max-columns-per-table` | `EASYBI_AI_ASK_MAX_COLUMNS` | `40` | Columns per candidate table. |
| `easybi.ai.ask.max-candidate-datasets` | `EASYBI_AI_ASK_MAX_DATASETS` | `5` | Datasets offered to the model. |
| `easybi.ai.ask.repair-rounds` | `EASYBI_AI_ASK_REPAIR_ROUNDS` | `2` | Times the model may fix an answer EasyBi could not use. |
| `easybi.ai.ask.selection-tables` | `EASYBI_AI_ASK_SELECTION_TABLES` | `40` | Tables in the compact list of the first step (name and a one-line description; at most 80). |
| `easybi.ai.ask.max-chosen-tables` | `EASYBI_AI_ASK_MAX_CHOSEN_TABLES` | `8` | Tables the model may pick from that list. |
| `easybi.ai.dashboard.min-charts` | `EASYBI_AI_DASHBOARD_MIN_CHARTS` | `4` | Charts a dashboard plan has at least (the planner is asked for this many; fewer go back to the model). |
| `easybi.ai.dashboard.max-charts` | `EASYBI_AI_DASHBOARD_MAX_CHARTS` | `8` | Charts a plan and a build may have at most (1 to 12). |
| `easybi.ai.dashboard.token-budget` | `EASYBI_AI_DASHBOARD_TOKEN_BUDGET` | `400000` | Tokens (prompt and answer, every model call) one dashboard build may use; `0` for no limit. Checked before each chart. |
| `easybi.ai.dashboard.max-seconds` | `EASYBI_AI_DASHBOARD_MAX_SECONDS` | `900` | Wall-clock time one build may take (30 to 3600); checked before each chart. |
| `easybi.ai.dashboard.rate-limit-wait-seconds` | `EASYBI_AI_DASHBOARD_RATE_LIMIT_WAIT_SECONDS` | `90` | How long a chart waits for the user's AI rate limit before it fails. |
| `easybi.ai.dashboard.max-context-tables` | `EASYBI_AI_DASHBOARD_MAX_CONTEXT_TABLES` | `12` | Catalog tables named to the planner (name and one line; builders only). |
| `easybi.ai.dashboard.max-context-datasets` | `EASYBI_AI_DASHBOARD_MAX_CONTEXT_DATASETS` | `6` | Datasets named to the planner (name, description, up to 20 field labels). |

Provider presets (any of them can be overridden by the properties above):

| Provider | Base URL | Auth | Token limit | Temperature | JSON output |
|---|---|---|---|---|---|
| `OPENAI` | `https://api.openai.com/v1` | `Authorization: Bearer` | `max_completion_tokens` | left out | `response_format: json_object` |
| `GEMINI` | `https://generativelanguage.googleapis.com` | `x-goog-api-key` header | `generation_config.max_output_tokens` | left out | `response_format` with JSON schema |
| `OPENAI_COMPATIBLE` | must be set | Bearer if a key is set | `max_tokens` | `0.2` | `response_format: json_object` |

### OpenAI

```sh
export EASYBI_AI_ENABLED=true
export EASYBI_AI_PROVIDER=OPENAI
export EASYBI_AI_API_KEY="$OPENAI_API_KEY"   # from your secret store
export EASYBI_AI_MODEL=<an OpenAI chat model you have access to>
```

Requests go to `POST https://api.openai.com/v1/chat/completions`.

### Google Gemini (Interactions API)

EasyBi uses Gemini's native Interactions API (`POST {base}/{api-version}/interactions`), not the OpenAI
compatibility layer. There is no default Gemini model; check Google's current model list and pick one.

```sh
export EASYBI_AI_ENABLED=true
export EASYBI_AI_PROVIDER=GEMINI
export EASYBI_AI_API_KEY="$GEMINI_API_KEY"   # sent only as the x-goog-api-key header
export EASYBI_AI_MODEL=<a Gemini model from the current model list>
# Optional:
# export EASYBI_AI_GEMINI_API_VERSION=v1beta
# export EASYBI_AI_GEMINI_API_REVISION=2026-05-20
# export EASYBI_AI_GEMINI_THINKING_LEVEL=low
```

EasyBi sends `store: false`, so interactions are not kept by the provider for later turns.

**API version.** Google documents the Interactions API as generally available on `v1`, but its REST examples use
`/v1beta/interactions`. EasyBi keeps `v1` as the default. If Gemini answers `404 Not Found` before any call has
succeeded with `v1`, EasyBi logs one warning suggesting `EASYBI_AI_GEMINI_API_VERSION=v1beta`. It does not switch
versions by itself; the request fails with 502 `The AI provider rejected the request; check the configured model
and AI settings`.

**Failed interactions.** A response with `status: "failed"` carries `errors[]` of `{code, message}`. If any code
looks like a safety block (contains `SAFETY`, `BLOCK`, `PROHIBIT`, `RECITATION`, `SPII` or `HARM`, any case),
EasyBi answers 422 `The AI provider declined to answer`. Otherwise it answers 502 `The AI provider failed: <code>`,
where `<code>` is the first error's code reduced to letters, digits, `_`, `.` and `-` (at most 64 characters).
The error `message` is never returned; it is logged on one line, shortened, with the key removed. A `failed`
response without errors, a `cancelled` one or one without text is reported as declined.

### Self-hosted model (vLLM or another OpenAI-compatible server)

```sh
export EASYBI_AI_ENABLED=true
export EASYBI_AI_PROVIDER=OPENAI_COMPATIBLE
export EASYBI_AI_BASE_URL=http://vllm.internal:8000/v1
export EASYBI_AI_MODEL=<the model name the server serves>
# Only if the server requires a key:
# export EASYBI_AI_API_KEY="$VLLM_API_KEY"
```

Requests go to `POST {base-url}/chat/completions`. If the server does not support `response_format`, set
`EASYBI_AI_RESPONSE_FORMAT=NONE`. EasyBi still reads the first JSON object out of the answer.

### Two AI channels

The server runs Ask on a hosted API model, but ingestion and metadata building may run on a local model. So there
are two independent channels, each with its own settings, provider client and per-user rate limiter:

| Channel | Properties | Features (`AiGateway.Feature`) |
|---|---|---|
| interactive | `easybi.ai.*` | `ASK` (Ask, its table selection and repair loop, conversations, Home, the eval harness), `EXPLAIN` (explain, feed narratives, daily briefing) |
| metadata | `easybi.ai.metadata.*` | `TABLE_DESCRIPTION` (single tables and description jobs), `GLOSSARY_DRAFT`, `EMBEDDING` (documents **and** Ask's question vector), `DOCUMENT_READ` (knowledge documents) |

- **Backward compatible.** Existing `EASYBI_AI_*` settings keep working: with `EASYBI_AI_METADATA_ENABLED` blank,
  the metadata channel uses the interactive settings (still with its own rate counter). Only
  `EASYBI_AI_METADATA_EMBEDDING_MODEL` applies in that case; other metadata settings are ignored with a warning.
- **Independent switches.** `EASYBI_AI_ENABLED=false` with `EASYBI_AI_METADATA_ENABLED=true` gives descriptions,
  drafts and embeddings on a local model while Ask is off; `EASYBI_AI_METADATA_ENABLED=false` turns metadata
  features off while Ask stays on. An enabled channel with invalid settings stops startup, naming its properties.
- **Startup log.** One line per channel: provider and models, never keys or URLs.
- **Audit.** Every `AI_REQUEST` event carries `channel` (`INTERACTIVE` or `METADATA`).
- **Status.** `GET /api/ai/status` returns `enabled` (any channel on), `provider` and `model` (the interactive
  channel's), the caller's `features`, and `channels[]`: `name`, `enabled`, `provider`, `model`, `embeddingModel`,
  `sharedWithInteractive` and the routed `features`. Never a base URL or key.
- **Embeddings.** Ask's question is embedded on the metadata channel with the same model as the stored documents,
  or the vectors would not be comparable. See the model guard under [Hybrid retrieval](#hybrid-retrieval-and-embeddings).

**Local model on the server (Ollama example).** Ollama serves an OpenAI-compatible API at `/v1`:

```sh
# deploy/.env
EASYBI_AI_METADATA_ENABLED=true
EASYBI_AI_METADATA_PROVIDER=OPENAI_COMPATIBLE
EASYBI_AI_METADATA_BASE_URL=http://host.docker.internal:11434/v1
EASYBI_AI_METADATA_MODEL=llama3.1:8b           # any chat model pulled into Ollama
EASYBI_AI_METADATA_EMBEDDING_MODEL=nomic-embed-text
EASYBI_AI_METADATA_TIMEOUT_SECONDS=180          # local models are slower
# EASYBI_AI_METADATA_RESPONSE_FORMAT=NONE       # if the server rejects response_format
```

The backend container reaches the host as `host.docker.internal` (`extra_hosts: host.docker.internal:host-gateway`
in `deploy/docker-compose.prod.yml`). On Linux that address is the docker bridge, so the model server must listen
there, not only on 127.0.0.1: for Ollama set `OLLAMA_HOST=0.0.0.0:11434` (or the bridge address, e.g.
`172.17.0.1:11434`) in its systemd unit, and keep the port closed to the internet with the firewall (allow only
the docker subnets, for example `ufw allow from 172.16.0.0/12 to any port 11434`). vLLM: `--host 0.0.0.0`;
LM Studio: "Serve on local network". After changing the embedding model, rebuild the embeddings.

### AI settings in the app

A platform administrator can set every channel setting in the app (**Admin → AI settings**) instead of, or on top
of, the environment variables: enabled, provider, base URL, API key, model, embedding model, timeout, max output
tokens, temperature, token-limit param, response format, rate limit per minute, and the Gemini api-version,
revision and thinking level.

- **Precedence.** A value saved in the app overrides the environment value. A field left blank falls back to the
  environment (`EASYBI_AI_*` / `EASYBI_AI_METADATA_*`), then to the provider's default, so an existing `deploy/.env`
  keeps working unchanged and stays the default. "Reset to environment" forgets everything saved for one channel.
  The page marks each value `App` (saved in the app) or `Env`.
- **Metadata fallback unchanged.** The metadata channel's `enabled` is `ON`, `OFF` or `SHARED` ("Same as
  interactive", what a blank `EASYBI_AI_METADATA_ENABLED` means); the saved values go through the same channel
  building and checks as the environment at startup.
- **Storage.** One row per channel in `ai_channel_setting` (Flyway V27); NULL columns mean "environment". The API key
  is encrypted with `EASYBI_SECRET_KEY` (AES-GCM, bound to the channel, like connection secrets) and is never
  returned: responses carry only `apiKeySet`, its `source` (`UI`, `ENVIRONMENT` or `NONE`) and, for keys of 16+
  characters, the last 4. Without `EASYBI_SECRET_KEY` a key cannot be saved in the app (409). A saved key that
  cannot be decrypted (the secret key changed) is ignored with a warning; the environment key applies.
- **Applied at runtime.** A save is validated, stored and swapped in atomically (`AiChannelRegistry`): requests
  already running finish on the channel they started with, the next ones use the new settings, no restart. A
  channel whose settings did not change keeps its provider and rate counter. At startup the saved settings apply
  over the environment; saved settings that no longer pass the checks are logged and ignored (the platform still
  starts on the environment). One backend instance per database is assumed: another instance sees a change only
  after a restart.
- **Embedding model.** When a save or reset gives the metadata channel another embedding model, the response says
  so (`embeddingModelChanged`), the stored vectors are ignored (`REINDEX_REQUIRED` on the embeddings status) and
  the page asks for confirmation before saving and links to the rebuild.
- **Security.** Only `PLATFORM_ADMIN` may read or change these settings (`@PreAuthorize`; the page is hidden for
  everyone else). This is deliberate: the base URL may point at hosts inside the server's network
  (`host.docker.internal` is the intended way to reach a local model), so letting anyone else set it would be a
  server-side request forgery risk. Every field is validated: provider and enum values, base URL `http`/`https`
  with a host and no user name, password, query or fragment, numeric ranges (timeout 1–600 s, max output tokens
  1–200,000, rate 1–10,000 per minute, temperature 0–2 or `omit`), Gemini version/revision formats, and length
  limits (URL and key 500, model names 200). Every save, reset and test is audited (`AI_SETTINGS_UPDATE`,
  `AI_SETTINGS_RESET`, `AI_SETTINGS_TEST` on `AI_CHANNEL`) with the fields changed, before and after; the key
  appears only as "saved in the app", "replaced", "environment" or "none".

| Endpoint (PLATFORM_ADMIN) | |
|---|---|
| `GET /api/admin/ai/settings` | `{channels: [{channel, fields: {<name>: {value, environment, source: UI\|ENVIRONMENT}}, apiKey: {apiKeySet, last4, source, environmentKeySet}, effective: {enabled, sharedWithInteractive, provider, baseUrl, model, embeddingModel, timeoutSeconds, maxOutputTokens, temperature, tokenLimitParam, responseFormat, rateLimitPerMinute, geminiApiVersion, geminiApiRevision, geminiThinkingLevel}, savedInUi, updatedBy, updatedAt}], providers, tokenLimitParams, responseFormats, thinkingLevels, secretKeyConfigured}`. `fields` names: `enabled`, `provider`, `baseUrl`, `model`, `embeddingModel`, `timeoutSeconds`, `maxOutputTokens`, `temperature`, `tokenLimitParam`, `responseFormat`, `rateLimitPerMinute`, `geminiApiVersion`, `geminiApiRevision`, `geminiThinkingLevel`. Base URLs are shown without credentials. |
| `PUT /api/admin/ai/settings/{interactive\|metadata}` | Body: the same field names (null or blank = environment) plus `apiKey` (a new key; blank or absent keeps the saved one) or `keyAction`: `KEEP` (default), `CLEAR` (send no key at all) or `ENVIRONMENT` (forget the saved key). Replaces what was saved for the channel. Answers `{settings, embeddingModelChanged, previousEmbeddingModel, embeddingModel}`; 400 with every problem found. |
| `POST /api/admin/ai/settings/{channel}/reset` | Forgets the channel's saved settings (409 if the environment alone is not valid). Same answer as PUT. |
| `POST /api/admin/ai/settings/{channel}/test` | Body optional `{"kind": "COMPLETION"\|"EMBEDDING"}`. Sends one tiny request (a "ping" completion, or one embedding with the embedding model) through the channel as saved, only when called. `{ok, channel, kind, provider, model, millis, message}`; `message` is the safe error text (never the key or the provider's body). |

### Errors from the provider

| Provider answer | EasyBi answer |
|---|---|
| 401 / 403 | 502 `AI provider rejected the credentials` |
| 429 | 503 `AI provider is rate limiting, try again` |
| timeout | 504 |
| 404 (Gemini on `v1`, before any success) | 502, plus one log warning suggesting `v1beta` |
| safety block, refusal or empty answer | 422 `The AI provider declined to answer` |
| Gemini `failed` with non-safety error codes | 502 `The AI provider failed: <code>` |
| output EasyBi cannot read after repairs | 502 |

The provider's response body is never passed on to the caller.

### Background description jobs

Only one AI description job runs at a time. If the application stops while a job is `RUNNING` (restart, crash,
killed process), the job is marked `FAILED` with `lastError` `Interrupted by restart` when the application is
ready again. Its progress counters are kept. Start a new job to carry on: it skips tables that already have a
description.

### Ask and proposed datasets

When no dataset fits a question, `POST /api/ai/ask` may return a `proposedDataset`. Every table alias and field
name in it is filled in, and they are the names the returned `query` uses. Send the proposal unchanged to
`POST /api/datasets`, set the new id as `query.datasetId`, and `POST /api/query` runs it.

How the proposal is made (the model never writes SQL and never gives joins):

1. **Table pick.** Search ranks up to `selection-tables` catalog tables. If there are more than
   `max-candidate-tables`, the model first gets a compact list (`tableId`, `schema.table`, one-line description of at
   most 120 characters, no columns) and answers `{"tableIds": [...]}` (at most `max-chosen-tables`; ids not in the
   list are ignored). With fewer tables this step is skipped.
2. **Fields.** Only the chosen tables are described in full: their columns, without the caller's hidden columns,
   masked ones marked. The model names the tables (`alias`, `tableId`, base table first) and the fields.
3. **Joins.** EasyBi builds the join tree from the base table along **verified** relationships only, through the
   join-path service (Neo4j when configured, else the platform database). Tables between them that the model did
   not name (bridge tables) are added, with a warning such as `Joined sales.order_line to link inventory.product`.
   - Several equally short paths: when exactly one uses only tables already named or joined, it is used.
     Otherwise the answer is a question back: `clarification: {id, question, options: ["a.x → b.id, then …", …]}`,
     with no query and no proposed dataset; `explanation` repeats the question.
   - The clarification is stored (table `ask_clarification`, with the verified path behind each option; the paths
     never leave the server). The user answers it **by id and option index**: `POST /api/ai/ask` with
     `{"clarificationId", "choice", "run"?}` (side panel), or `POST /api/conversations/{id}/messages` with the same
     fields when it belongs to that conversation. Only the owner can answer (else `404`; a conversation's
     clarification only in its conversation), and `choice` must be an offered option (else `400`). The stored
     question is asked again, and the planner uses exactly the chosen path, but only while it is still one of the
     verified paths it finds; otherwise it asks again. Row and column security apply as for any answer.
   - In a conversation, every path chosen so far applies to later questions too, so the same clarification is not
     asked again. The answering USER message carries `clarificationId` and `choice` (the option in words); its
     `question` is the question asked again. Clarifications outside conversations are deleted with the conversation
     retention (`easybi.conversations.retention-days`).
   - No verified path: a table no field uses is left out with a warning (`… was left out: no verified relationship
     links it to …`); a table the fields use is sent back to the model for correction (repair rounds), and the
     final error says that no verified relationship links the tables.
4. The resolver and the query compiler then check the proposal as the caller (row and column security included),
   and their errors go back to the model as before.

If the table pick cannot be read (no JSON, or no `tableIds`), Ask falls back to the earlier behaviour: the best
`max-candidate-tables` tables by search, offered with their foreign keys, and a warning says so. Each step is one AI
request audited as `AI_REQUEST` (the pick with `step: tableSelection`).

### Saving an answer in one step

`POST /api/ai/ask/save` (201) saves an Ask answer as a report, creating its proposed dataset first when it has one,
in one transaction (if the report cannot be saved, the dataset is not kept either):

```json
{"workspaceId": 3, "proposedDataset": { ...as returned by Ask... }, "datasetName": "Orders by status",
 "conversationId": 12, "reportName": "Revenue by status", "description": null,
 "visual": {"type": "BAR", "options": {...}}, "query": { ...as returned by Ask... }, "note": null}
```

- Send exactly one of `datasetId` (the answer uses an existing dataset) and `proposedDataset`; `datasetName`
  replaces the proposal's name (blank keeps it). `query.datasetId` is ignored; the saved report points at the
  dataset. `note` defaults to "Created from an AI answer".
- Rights are those of saving the two one after the other: workspace CONTRIBUTOR or ADMIN (else 403, and 404 for
  non-members), and for a proposed dataset a role that may build datasets (else 403). The dataset goes through
  `DatasetService.create` (resolver, as the caller) and is saved as a **draft**, so the publish guard applies when it
  is published; the report goes through `ReportService.create` (query validation). A name already taken is 409.
- **Reuse:** a dataset created this way is remembered (table `ai_saved_dataset`) with the scope it was saved in and
  the saving user: `conversation:<id>` when `conversationId` is given, `panel` for the side panel, `build:<id>` for a
  dashboard build. A later proposal in the same scope by the same user reuses a remembered dataset when it is still
  readable and in the workspace, has the same join tree (base table, and each join's parent table, table, join type
  and columns, aliases aside), has every proposed field under the same name from the same table and column with the
  same role, and the query still validates on it. Otherwise a new dataset is created.
- Answer: `{"reportId", "reportName", "datasetId", "datasetName", "dataset": "EXISTING" | "CREATED" | "REUSED"}`.
  Audited as `AI_ANSWER_SAVED` (report id; workspace, dataset id, outcome and scope), besides the usual
  `DATASET_CREATED` and `REPORT_CREATED`.

### Dashboards from one request

A user describes a dashboard ("Finance overview for closed work orders by state and month"); EasyBI plans it, the
user reviews the plan, and a background job builds it. Endpoints (workspace CONTRIBUTOR or ADMIN, as creating reports
and dashboards; viewers get 403):

| Endpoint | What it does |
|---|---|
| `POST /api/ai/dashboards/plan` `{workspaceId, request}` | One AI call (interactive channel, rate-limited like Ask, repair rounds as Ask). Returns `{title, description, charts: [{question, visual, size}], warnings, repairRounds}`. Nothing is saved. |
| `POST /api/ai/dashboards/builds` `{workspaceId, name, description, request, charts}` | Starts the build of the reviewed plan (202). One build per user at a time (409). |
| `GET /api/ai/dashboards/builds/{id}` | The build and its charts, for polling. Only the user who started it (else 404). |
| `POST /api/ai/dashboards/builds/{id}/cancel` | Stops the build before its next chart (409 when it is not running). |
| `POST /api/ai/dashboards/builds/{id}/charts/{ordinal}/retry` | Builds one chart that failed, was skipped or cancelled again (202) and adds it below the dashboard (a new version), or creates the dashboard if there is none. |

**Plan.** The prompt (`dashboard-plan-3`, recorded as `promptVersion` on the `AI_REQUEST` audit event) asks for a
title, a one-sentence description and `min-charts` to `max-charts` charts, each a short, self-contained business
question for Ask, a visual (KPI for headline numbers, LINE or AREA for trends, BAR or COLUMN for comparisons,
STACKED_BAR, PIE or DONUT for shares, TABLE for lists, MATRIX for a cross-tab by two groupings; and only when the
request asks for them, GAUGE for one number against a target or maximum, FUNNEL for process stages, TREEMAP for parts
of a whole, WATERFALL for changes adding up to a total, HEATMAP for a measure by two groupings, MAP for a measure by
country or by latitude and longitude) and a size (SMALL, MEDIUM, LARGE). Everyday names are understood ("KPI card",
"doughnut", "pivot table", "cross-tab", "dial", "tree map", "heat map", "choropleth", "world map", "bubble map" and so
on). Its answer schema:

```json
{"title": "string", "description": "string",
 "charts": [{"question": "string",
             "visual": "TABLE|BAR|COLUMN|LINE|AREA|PIE|DONUT|KPI|STACKED_BAR|SCATTER|COMBO|MATRIX|GAUGE|FUNNEL|TREEMAP|WATERFALL|HEATMAP|MAP",
             "size": "SMALL|MEDIUM|LARGE"}]}
```

It is grounded with what Ask retrieves for the request, kept small, in data blocks: `datasets` (the matching
datasets the caller may read: name, description, up to 20 visible field labels), `tables` (catalog tables by
keyword and embedding retrieval: `schema.table` and one line; only for callers who may build datasets) and
`metrics` (approved glossary METRIC terms named in the request or defined over a retrieved table: name and
definition). Checks: a title; blank and repeated questions are dropped; fewer than `min-charts` usable charts go back
to the model; more than `max-charts` are cut (warning); an unknown visual becomes BAR and an unknown size MEDIUM
(warning).

**Build.** Each chart is one Ask question, asked as the user with the same retrieval, agent (or single pass, as
`easybi.ai.agent.enabled` says), security, examples and repair rounds as the interactive Ask. Before each chart the
job checks cancel, the token budget and the time limit, then waits for the user's AI rate limit (up to
`rate-limit-wait-seconds`). The answer is saved with the one-step save in the scope `build:<id>`, with free names
("Name (2)" when taken). Once the first chart's dataset is saved, later questions usually find it, because Ask
offers existing datasets first; a proposal of the same dataset is reused. The report's visual is the planned one when
the query fits it (KPI: one measure and no dimension; PIE/DONUT: one of each; bar-like and line charts: one or two
dimensions; SCATTER: two measures; COMBO: one dimension; MATRIX: one to six dimensions and one to ten measures;
GAUGE: no dimension and one to three measures; FUNNEL and WATERFALL: one dimension and one measure; TREEMAP: one or
two dimensions and one measure; HEATMAP: two dimensions and one measure; MAP: one to three dimensions and one
measure), else the answer's, else TABLE; options are the web app's version 1 shape with the title on (wells are derived from
the query). Tables and matrices are laid out full width below the charts.

Chart outcomes: `DONE` (with report and dataset), `FAILED` with the reason (Ask had no answer, needs a choice
between join paths, the provider failed, the answer could not be saved, the rate limit), `SKIPPED` (budget, time limit
or a provider configuration error stopped the build; `stopReason` TOKEN_BUDGET, TIME_LIMIT or PROVIDER_ERROR) and
`CANCELLED`. The dashboard is created with the charts that worked; build status `SUCCEEDED` (every chart), `PARTIAL`,
`FAILED` (no chart worked, no dashboard) or `CANCELLED` (charts finished before the cancel are kept on the dashboard).
A restart marks running builds `FAILED`. Tables `ai_dashboard_build` and `ai_dashboard_build_chart` (Flyway V37) keep
builds, with the tokens and time each chart used. Audit events: `AI_DASHBOARD_BUILD_STARTED`, `_FINISHED` (status,
charts built, dashboard, stop reason, tokens), `_CANCELLED` and `_RETRY`, plus every `AI_REQUEST`, `REPORT_CREATED`,
`DATASET_CREATED` and `DASHBOARD_CREATED`.

**Layout** (12-column grid): KPI tiles first, up to four to a row sharing it equally (12, 6, 4 or 3 wide, 3 rows
high); then the charts in two columns (6 wide, 6 high) in plan order, a LARGE chart on a full row (7 high) and a chart
left alone in its row widened to the full row; tables last, each a full row, 8 high. A retried chart goes below the
existing tiles.

### Ask prompt and query schema (`ask-2`)

The Ask prompt is versioned: `AskService.PROMPT_VERSION` (now `ask-2`) is recorded with every eval run. Version
`ask-2` teaches the model the full query definition of [Queries](#queries), in the structured output schema and in
the rules:

- `measures[].modifier`: `{type, along, partitionBy, periods, direction}` (percent of total, running total, rank,
  moving average, previous period and same period last year).
- `calculatedFields`: `[{name, expression, label, format}]` in the [formula language](#formula-language), usable by
  name in dimensions, measures, filters, HAVING, top N and sort. A measure on an aggregate formula uses aggregation
  `NONE`.
- `having`: `[{field, aggregation, operator, values}]`; `field` is a result column (`row_count`,
  `<field>__<aggregation>`, with a modifier suffix) or a field with an aggregation.
- `topN`: `{field, aggregation, n, direction: TOP|BOTTOM, partitionBy, others}`.

Empty optional values the model sends (`""`, `"NONE"`, `null` for a modifier, aggregation, `having`, `topN`,
`calculatedFields` or `sort`) are dropped before the query is read. When EasyBi rejects an answer, the repair round
sends the message plus the machine-readable `errors[]` of
[Errors for clients](#errors-for-clients-and-the-ai-repair-loop) as JSON: `code`, `message`, `path` (inside the
answer's `query`, or its `dataset`), `field`, and for formulas `position`, `length` and the `excerpt` of the
expression they point at (at most 10 errors). Two-step table selection, verified joins, clarifications, security
as the caller and the bounded number of repair rounds are unchanged.

### Hybrid retrieval and embeddings

Ask finds candidate tables and datasets with three ranked lists, fused by reciprocal rank (each list adds
`weight / (k + rank)` to an item):

1. **Keywords**: full-text and trigram search over table and column names and descriptions (always on).
2. **Embedding similarity** (when embeddings are on): the question is embedded and compared, by cosine distance in
   pgvector, with the embedded tables, columns and approved glossary terms; a column or term hit counts for its
   table (a term through its mappings). Datasets are compared through their own text and their fields.
3. **Glossary pins**: tables mapped to approved glossary terms found in the question. Their weight (3 by default)
   keeps them first.

Embeddings run on the metadata channel (model `easybi.ai.metadata.embedding-model`, else
`easybi.ai.embedding-model`); the question is embedded there too, with the same model as the documents. Without an
embedding model, or when embedding the question fails, Ask uses lists 1 and 3 only; nothing breaks and
`GET /api/ai/embeddings/status` says why (`retrievalMode: KEYWORD_ONLY` with a `reason`).

**What is embedded.** Active catalog tables (name, words of the name, description, up to 120 column names),
columns (name, table, type, description), approved glossary terms (name, synonyms, definition), datasets (name,
description) and dataset fields and calculated fields (label, name, description, formula). Rejected AI
descriptions are left out. Each text is capped at `max-text-chars`. `scope-schemas` limits tables and columns to
some schemas (dev: `bpa_final_1`); terms and datasets are always included.

**Storage.** Table `ai_embedding` (Flyway V24) keeps, per object and model, the vector, the model name, its
dimension and a SHA-256 hash of the text. A rebuild embeds only objects that are new or whose text (hash) or
dimension changed, removes the vectors of objects that are gone and of other models, and creates a partial vector
index per dimension: HNSW by default (`vector(n)` up to 2,000 dimensions, `halfvec(n)` up to 4,000; above that,
search is exact). The migration enables the `vector` extension when the database allows it. Without pgvector,
embeddings are unavailable and Ask stays keyword-only. The platform image `pgvector/pgvector:pg17` has it.

**Model guard.** Search only compares vectors stored under the configured embedding model and with the question's
length. Vectors of another model (for example after moving embeddings to a local model), or stored with another
length than `easybi.ai.embeddings.dimensions`, are ignored: the status says `reason: REINDEX_REQUIRED` and Ask stays
keyword-only until a rebuild, which removes the old rows. A question vector whose length differs from the stored
one is dropped (logged) rather than compared. The guard keys on the model name: the same name served by another
provider counts as the same model, so rebuild with `full: true` after such a switch.

**Jobs.** A rebuild is a background job (one at a time). Texts are sent in batches of `batch-size`, at most
`requests-per-minute` requests, with `max-retries` retries and growing pauses on errors. Bad credentials, a
rejected request or an unsupported model stop the job at once, and so do 3 failed batches in a row (`lastError`
starts with `Stopped: `). Every request is audited as `AI_REQUEST` with feature `EMBEDDING` (provider, model,
number of texts and characters; never the texts). A job running when the application stops is marked `FAILED` at
the next start.

Providers (the model is `EASYBI_AI_EMBEDDING_MODEL`, with the same provider, address and key as the chat model):

| Provider | Request | Notes |
|---|---|---|
| `OPENAI` | `POST https://api.openai.com/v1/embeddings` (`model`, `input[]`, optional `dimensions`) | For example `text-embedding-3-small` (1536). |
| `GEMINI` | `POST {base}/{embeddings.gemini-api-version}/models/{model}:batchEmbedContents` | `gemini-embedding-2` (3072 by default) gets the documented task prefixes (`task: search result \| query: …` for questions, `title: none \| text: …` for documents); `gemini-embedding-001` and older models get `taskType` `RETRIEVAL_QUERY` / `RETRIEVAL_DOCUMENT`. `dimensions` is sent as `outputDimensionality`. |
| `OPENAI_COMPATIBLE` | `POST {base-url}/embeddings` | Any server with an OpenAI-style embeddings endpoint (vLLM, Ollama and others). |

```sh
# OpenAI
export EASYBI_AI_EMBEDDING_MODEL=text-embedding-3-small
# Gemini
export EASYBI_AI_EMBEDDING_MODEL=gemini-embedding-2
export EASYBI_AI_EMBEDDINGS_DIMENSIONS=1536      # optional: smaller vectors, indexable as vector(1536)
# Self-hosted
export EASYBI_AI_EMBEDDING_MODEL=<the embedding model the server serves>
```

Changing the model or the dimension needs a rebuild; until then, Ask stays keyword-only for the new model.

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `easybi.ai.embeddings.dimensions` | `EASYBI_AI_EMBEDDINGS_DIMENSIONS` | model default | Vector length to ask for (OpenAI `dimensions`, Gemini `outputDimensionality`). |
| `easybi.ai.embeddings.batch-size` | `EASYBI_AI_EMBEDDINGS_BATCH_SIZE` | `64` | Texts per request (at most 256). |
| `easybi.ai.embeddings.requests-per-minute` | `EASYBI_AI_EMBEDDINGS_REQUESTS_PER_MINUTE` | `60` | Pace of a rebuild job. |
| `easybi.ai.embeddings.max-retries` | `EASYBI_AI_EMBEDDINGS_MAX_RETRIES` | `3` | Retries per batch (at most 10). |
| `easybi.ai.embeddings.scope-schemas` | `EASYBI_AI_EMBEDDINGS_SCOPE_SCHEMAS` | all | Comma-separated schemas whose tables and columns are embedded. |
| `easybi.ai.embeddings.index-type` | `EASYBI_AI_EMBEDDINGS_INDEX_TYPE` | `HNSW` | `HNSW`, `IVFFLAT` or `NONE`. |
| `easybi.ai.embeddings.gemini-api-version` | `EASYBI_AI_EMBEDDINGS_GEMINI_API_VERSION` | `v1beta` | Path version of Gemini's embeddings API. |
| `easybi.ai.embeddings.max-text-chars` | `EASYBI_AI_EMBEDDINGS_MAX_TEXT_CHARS` | `2000` | Characters per embedded text (100–8000). |
| `easybi.ai.retrieval.rrf-k` | `EASYBI_AI_RETRIEVAL_RRF_K` | `60` | `k` of reciprocal-rank fusion. |
| `easybi.ai.retrieval.keyword-weight` | `EASYBI_AI_RETRIEVAL_KEYWORD_WEIGHT` | `1.0` | Weight of the keyword list. |
| `easybi.ai.retrieval.vector-weight` | `EASYBI_AI_RETRIEVAL_VECTOR_WEIGHT` | `1.0` | Weight of the embedding list. |
| `easybi.ai.retrieval.glossary-weight` | `EASYBI_AI_RETRIEVAL_GLOSSARY_WEIGHT` | `3.0` | Weight of glossary pins. |
| `easybi.ai.retrieval.vector-pool` | `EASYBI_AI_RETRIEVAL_VECTOR_POOL` | `60` | Nearest embedded objects looked at per question (at most 500). |
| `easybi.ai.retrieval.min-dataset-similarity` | `EASYBI_AI_RETRIEVAL_MIN_DATASET_SIMILARITY` | `0.5` | Cosine similarity a dataset needs to be ranked by meaning. |

Endpoints (`PLATFORM_ADMIN` or `DATA_ADMIN`):

| Method and path | Answer |
|---|---|
| `GET /api/ai/embeddings/status` | `{available, retrievalMode: HYBRID\|KEYWORD_ONLY, reason, message, provider, model, configuredDimensions, dimension, pgvector, indexType, indexPresent, scopeSchemas, objects: [{type, total, embedded}], lastJob, retrieval: {rrfK, keywordWeight, vectorWeight, glossaryWeight, vectorPool, minDatasetSimilarity}}`. `reason`: `AI_DISABLED`, `NO_EMBEDDING_MODEL`, `PROVIDER_UNSUPPORTED`, `PGVECTOR_MISSING`, `NOT_EMBEDDED`, `REINDEX_REQUIRED` or null; `provider` and `model` are the metadata channel's. `type`: `TABLE`, `COLUMN`, `GLOSSARY_TERM`, `DATASET`, `DATASET_FIELD`. |
| `POST /api/ai/embeddings/rebuild` | Body optional `{"full": true}` (re-embed everything). 202 with the job: `{id, status: RUNNING\|SUCCEEDED\|FAILED\|CANCELLED, model, fullRebuild, triggeredBy, total, processed, embedded, unchanged, removed, failed, requests, dimension, cancelRequested, startedAt, finishedAt, lastError}`. 409 when a job is running, no embedding model is configured or pgvector is missing; 503 when the assistant is off. |
| `GET /api/ai/embeddings/jobs?limit=20` | Latest jobs, newest first. |
| `GET /api/ai/embeddings/jobs/{id}` | One job (404 if unknown). |
| `POST /api/ai/embeddings/jobs/{id}/cancel` | Asks a running job to stop after its current batch (409 if not running). |

### Eval harness (Ask accuracy)

A **gold set** is a versioned JSON file of questions with the expected answer at the level of the query
definition. EasyBi ships `src/main/resources/eval/bpa_final_1.v1.json`: 68 questions on the `bpa_final_1` schema
(18 easy, 30 medium, 20 hard). They cover single tables, counts and groups, filters, relative dates, time grains,
1–3 hop joins, per-group and overall top N, HAVING, measure modifiers (percent of total, running total, rank,
previous period, moving average), calculated fields (ratios, date differences, CASE) and distinct counts. Extra
gold sets can be put in `easybi.ai.eval.gold-set-dir`. The tests use `src/test/resources/eval/fixture_sales.v1.json`.

```json
{"id": "bpa_final_1.v1", "version": 1, "name": "…", "schema": "bpa_final_1",
 "questions": [{"id": "q55", "question": "What share of audit log entries does each category have?",
   "difficulty": "HARD", "categories": ["single-table", "modifier", "percent-of-total"],
   "expected": {"tables": ["act_audit_log"], "dimensions": [{"column": "act_audit_log.category"}],
                "measures": [{"column": null, "aggregation": "COUNT", "modifier": "PERCENT_OF_TOTAL"}]},
   "result": {"rowCount": 11}}]}
```

The file name (without `.json`) must equal `id`. Columns are written `table.column`; a schema may be put in front
and is then compared only in strict mode. `expected.filters[].values: null` accepts any values;
`having[].column: null` is the row count; `topN` is `{n, direction, perGroup}`; `calculated: [{columns, aggregate}]`
asks for a formula that reads those columns (`aggregate` true, false, or null for either). `result` (optional)
checks the executed rows: `rowCount`, `minRows`, `maxRows`, `scalar` (a number in the first row, within
`tolerance`, default 0.01) and `containsValues`. Broken files are skipped with a warning.

**A run** asks every question through Ask: as the user who started it, with their row and column security, outside
the per-user rate limit, and in draft mode so nothing is saved. It then scores each draft:

- `recallAtK`: the share of the expected tables among the top `k` tables retrieval offers (default 10).
- `tableRecall`: the share of the expected tables in the draft's dataset (existing or proposed).
- `definitionScore`: the mean F1 over the components that are expected or drafted (dimensions with time grain,
  measures with aggregation and modifier, filters, HAVING, top N, calculated fields). Field names do not matter:
  fields are resolved to their source columns, and formulas are followed. A top N answered as a sort plus a limit
  counts.
- `exactMatch`: table recall 1 and every component F1 1.
- With `execute` (default true) the draft's query runs, and `executionOk` and (when the question has `result`
  checks) `resultMatch` are recorded. A proposed dataset is compiled with the caller's security and run read-only,
  audited as `AI_EVAL_QUERY`, and never saved.

Each result has the `outcome` `ANSWERED`, `CLARIFICATION`, `NO_ANSWER` (Ask answered 422) or `ERROR`. The metrics,
overall and `byDifficulty` and `byCategory`, are: `questions`, `answered`, `clarifications`, `noAnswer`, `errors`,
`meanRecallAtK`, `meanTableRecall` and `meanDefinitionScore` (unanswered questions count as 0), `exactMatchRate`,
`executed`, `executionSuccessRate`, `resultChecks` and `resultMatchRate`. Each run records the provider, model,
embedding model, prompt version, options and retrieval settings (with `mode` `HYBRID` or `KEYWORD_ONLY`). Provider
configuration failures (bad credentials, rejected requests) stop the run as `FAILED`.

Endpoints (`PLATFORM_ADMIN` or `DATA_ADMIN`; one run at a time):

| Method and path | Answer |
|---|---|
| `GET /api/ai/eval/gold-sets` | `[{id, version, name, description, schema, questions, difficulties: {EASY: n, …}, categories: {join: n, …}}]` |
| `GET /api/ai/eval/gold-sets/{id}` | The whole gold set. |
| `POST /api/ai/eval/runs` | Body `{goldSetId, workspaceId, questionIds?, limit?, k?, execute?, strictSchema?, agent?, examples?}` (`examples: true` shows the model verified examples like interactive Ask; off by default, since an example made from a gold question answers it). 202 with the run: `{id, goldSetId, goldSetVersion, status: RUNNING\|SUCCEEDED\|FAILED\|CANCELLED, workspaceId, triggeredBy, provider, model, embeddingModel, promptVersion, options, retrievalConfig, total, processed, metrics, startedAt, finishedAt, lastError, results}`. 400 bad input, 404 unknown gold set, 409 a run is already running, 503 assistant off. |
| `GET /api/ai/eval/runs?goldSetId=&limit=50` | Runs, newest first (without results). |
| `GET /api/ai/eval/runs/{id}` | The run with `results[]`: `{ordinal, questionId, question, difficulty, categories, outcome, retrievedTables, recallAtK, tableRecall, definitionScore, exactMatch, executed, executionOk, resultMatch, repairRounds, millis, components: {dimensions: {expected, drafted, matched, f1}, …}, draft: {datasetId, proposedDataset, query, title, clarification?}, error}`. |
| `POST /api/ai/eval/runs/{id}/cancel` | Stops a running run after the current question (409 if not running). |

**From a terminal or CI.** This needs a configured provider and calls the real model:

```sh
java -jar target/easybi-backend-*.jar --spring.main.web-application-type=none \
  --easybi.ai.eval.cli.gold-set=bpa_final_1.v1 --easybi.ai.eval.cli.username=bi.admin \
  --easybi.ai.eval.cli.workspace-id=1 --easybi.ai.eval.cli.output=eval-run.json \
  --easybi.ai.eval.cli.min-definition-score=0.6   # optional; so are cli.k and cli.execute
```

It exits with 0 when the run succeeded (and met the minimum score), 1 when it did not, and 2 when it could not
start. The run is also stored and listed by the API.

**In the build.** `./mvnw -Peval verify` runs only `AskEvalIT`: the fixture gold set against the stub AI (never a
real model), written to `target/eval/fixture_sales.v1.json`. The same test is part of `./mvnw verify`.

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `easybi.ai.eval.gold-set-dir` | `EASYBI_AI_EVAL_GOLD_SET_DIR` | none | Folder of extra gold sets (`*.json`). |
| `easybi.ai.eval.question-delay-millis` | `EASYBI_AI_EVAL_QUESTION_DELAY_MILLIS` | `0` | Pause between questions (provider rate limits). |
| `easybi.ai.eval.cli.*` | | none | The command-line run above; off unless `gold-set` is set. |

## Datasets

`POST /api/datasets`, `PUT /api/datasets/{id}` and `POST /api/datasets/validate` take `tables` and an optional
`fields` list.

- Without `fields` (null), every column becomes a field.
- In an explicit `fields` list, a field without a `name` gets one from its column, the same way.

Field names must be unique. If a name is already taken, a joined table's field becomes `<alias>_<column>`, for
example `procdef_name`. If that is taken too, `_2`, `_3` and so on are added. Names given explicitly are kept and
reserved first, so a generated name never takes one.

If two fields are given the same name explicitly, the request fails with 400. The message names both fields, for
example `Two fields are named 'name': p.name (wf.procdef) and t.name (wf.task); give them different names`.

### Join types and range conditions

Each joined table in `tables` is `{alias, tableId, parentAlias, joinType, cardinality, joinColumns,
rangeConditions}`. A table that one foreign key links to its parent needs only `alias`, `tableId` and
`parentAlias`. Every other join is `MANUAL` and needs `joinType` (and `cardinality`, except as noted below).

| `joinType` | Conditions | Security | Limits |
|---|---|---|---|
| `LEFT`, `INNER` | `joinColumns` (key equality) and/or `rangeConditions` | The joined table's row policy goes in its `ON` clause | — |
| `FULL` | `joinColumns` only | Each side is read as a derived table that applies its own row policy and leaves hidden columns out; the two filtered results are then full-joined on the keys alone, so rows outside either policy never appear, matched or not, and the base table's policy is not put in `WHERE` (rows only the joined side has are kept) | The FULL-joined table must be a leaf (no table joins to it). Not on MySQL or MariaDB, which have no `FULL OUTER JOIN`: saving such a dataset there answers `400`, and a query of an older dataset answers `400 JOIN_NOT_SUPPORTED`. We reject rather than emulate (a `LEFT … UNION … RIGHT` rewrite would have to repeat every policy and filter twice). |
| `CROSS` | none (`joinColumns` and `rangeConditions` must be empty) | The crossed table's row policy goes in `ON` (`on <policy>`, else `on true`); like `INNER`, a restricted crossed table that a query does not use still restricts it through `EXISTS` | At most `easybi.dataset.cross-join-max-rows` rows (default 1,000), checked when the dataset is saved: from the catalog row estimate, or else with a capped count on the source (`select count(*) from (select 1 … limit cap + 1)`). Larger tables answer `400`. `cardinality` defaults to `ONE_TO_MANY`. |

A **range condition** is `{parentColumn, operator, childColumn, childEndColumn, endInclusive}` and compares columns
only, never expressions:

- `LT`, `LTE`, `GT`, `GTE` read `parent.parentColumn <op> child.childColumn`.
- `BETWEEN` reads `child.childColumn <= parent.parentColumn < child.childEndColumn`. The start is inclusive. The
  end is exclusive unless `endInclusive: true`. A `NULL` end is open-ended (for example "valid until further
  notice"); a `NULL` start never matches. `childEndColumn` is required for `BETWEEN` and refused otherwise.
- Both sides must be numbers, or dates and timestamps (`400` otherwise). At most 5 conditions per join.
- Range joins are `INNER` or `LEFT`, always `MANUAL`. Their cardinality defaults to `MANY_TO_ONE`, but EasyBI treats
  it as unknown: a SUM, AVG or COUNT on either side of a range or CROSS join gets the fan-out warning (unless the
  join is there only for another measure: see
  [Measures from several one-to-many tables](#measures-from-several-one-to-many-tables-multi-fact)).

Every column a join compares (key columns, range columns, both ends of `BETWEEN`) goes through the column policy
check: a hidden or masked one makes queries that need the join fail with `403 JOIN_KEY_RESTRICTED`. Range and CROSS
joins are never backed by a verified relationship, so publishing needs a reviewer's acknowledgement (see
[Dataset publish guard](#dataset-publish-guard)).

### Calculated fields on a dataset

The same three endpoints take an optional `calculatedFields` list (at most 200). Each one is written in the
[formula language](#formula-language) and is stored with the dataset (table `bi_dataset_calculated_field`).

```json
"calculatedFields": [
  {"name": "margin", "label": "Margin", "expression": "SUM([revenue]) - SUM([cost])", "format": "CURRENCY"},
  {"name": "size_band", "expression": "IF([units] >= 30, 'big', 'small')"}
]
```

- `name` follows the field-name rule (`[a-z][a-z0-9_]{0,62}`) and must not clash with a field or another
  calculated field. `label` (at most 200 characters) and `description` (at most 2,000) are optional.
- `role`, `aggregation` and `format` are optional and filled in:
  - An **aggregate** formula (one that uses SUM, AVG, MIN, MAX, COUNT or COUNT_DISTINCT) is a MEASURE with
    aggregation NONE. It cannot be a DIMENSION and cannot be given an aggregation.
  - A **row** formula that gives a number is a MEASURE with SUM. Any other row formula is a DIMENSION; when it is
    used as a measure, it is counted.
- On `PUT`, leaving `calculatedFields` out (null) keeps the current ones, and `[]` removes them all.
- Every formula is checked on save. An error comes back as a 400 at `calculatedFields[i].expression` (see
  [Errors](#errors-for-clients-and-the-ai-repair-loop)). This includes a formula that refers to a field the request
  removes.
- `GET /api/datasets/{id}` and `POST /api/datasets/validate` return each calculated field with its `dataType`,
  `kind` (`ROW` or `AGGREGATE`), `references` (the fields it names directly) and `access`. `access` is `HIDDEN`
  when the caller can't use a field the formula needs.
  - If the source has changed and a formula no longer works, the field comes back with an `error` (same shape as
    below) and the dataset's warnings say so.

## Custom SQL tables

A custom SQL table (a "virtual table") is one read-only `SELECT` on a connection, saved with a name and used like a
table: it appears in the catalog as schema `easybi_virtual`, object type `VIRTUAL`; datasets use it (joins are
manual, there are no keys), and row and column policies attach to it as to any table. Queries embed it as a derived
table, `(<sql>) as "t0"`, with the caller's security on top, so a row policy on the custom table filters its rows.

**Policies of the tables the SQL reads do not apply inside it** (EasyBI cannot see into the SQL). Creating or
validating one therefore warns about every table it reads that has row or column policies; add matching policies to
the custom SQL table. For that reason only `PLATFORM_ADMIN` and `DATA_ADMIN` (the "authors" below) may validate,
create, change, refresh or delete one; BI developers, stewards and auditors can read them.

| Method and path | Roles | Notes |
|---|---|---|
| `GET /api/virtual-tables?connectionId=` | `PLATFORM_ADMIN`, `DATA_ADMIN`, `BI_DEVELOPER`, `DATA_STEWARD`, `AUDITOR` | List. |
| `GET /api/virtual-tables/{id}` | same | `404` unknown. |
| `POST /api/virtual-tables/validate` | authors | Body `{connectionId, sql}`. Checks and runs the SQL with no rows; answers `{columns: [{name, dataType, nullable}], tables: ["schema.table"], warnings}`. |
| `POST /api/virtual-tables` | authors | Body `{connectionId, name, description?, sql}`; `201` view. `409` for a name the connection already has. |
| `PUT /api/virtual-tables/{id}` | authors | Body `{description?, sql?}` (a missing `sql` keeps the current one, re-checked); status back to `OK`. |
| `POST /api/virtual-tables/{id}/refresh` | authors | Runs the SQL again: same columns → `OK`; different columns → `SOURCE_CHANGED` with `drift: {added, removed, changed}` and the catalog follows; the SQL fails → `ERROR` with `lastError` (catalog kept). |
| `DELETE /api/virtual-tables/{id}?force=false` | authors | `204`; `409` while datasets use it unless `force=true` (they then answer `409 … no longer exists`). |

The view: `{id, connectionId, connectionKey, connectionName, name, description, sql, status (OK|SOURCE_CHANGED|ERROR),
columns, drift, lastError, checkedAt, catalogTableId, schema: "easybi_virtual", datasetCount, warnings, createdBy,
createdAt, updatedBy, updatedAt}`. `name` matches `[a-z][a-z0-9_]{0,62}`; `description` ≤ 2000 characters; the SQL
≤ 20,000 characters. Everything is audited (`VIRTUAL_TABLE_CREATED|UPDATED|REFRESHED|DELETED`). Custom SQL tables
are not profiled, copied or scanned (scans leave the `easybi_virtual` schema alone).

**What SQL is accepted.** Exactly one statement (trailing `;` ignored) that is a `SELECT`, with CTEs, subqueries,
window functions and set operations, parsed with [JSqlParser](https://github.com/JSQLParser/JSqlParser) 5.3
(Apache 2.0 / LGPL 2.1, about 2 MB, no further dependencies), per engine (PostgreSQL, MySQL/MariaDB with `#` and
backtick quoting, SQL Server with `[ ]`). Refused with `400` and `errors: [{code, message, path: "sql",
position?}]`: `EMPTY_SQL`, `SQL_TOO_LONG`, `INVALID_SQL` (unterminated quote or comment), `MULTIPLE_STATEMENTS`,
`NOT_A_SELECT` (DML, DDL, `EXPLAIN`, `CALL`, …), `SELECT_INTO`, `LOCKING_CLAUSE` (`FOR UPDATE/SHARE`, `LOCK IN SHARE
MODE`, SQL Server lock hints), `FORBIDDEN_FUNCTION` (`pg_sleep`, advisory locks, `lo_*`, `dblink`, `xp_*`, `sp_*`,
`sleep`, `benchmark`, `load_file`, `get_lock`, `openrowset`, …), `EXECUTABLE_COMMENT` (MySQL `/*! */`),
`PARAMETERS_NOT_ALLOWED` (`:name`, `?`), `UNSUPPORTED_QUOTING` (quoting EasyBI's parameter binding cannot follow, such
as `$$it's$$` or `'it\'s'`), `PARSE_ERROR`, `UNSUPPORTED_BY_ENGINE` (SQL Server: `WITH`, or `ORDER BY` without
`TOP`/`OFFSET`), `SQL_FAILED` (the source refused it; its message), `INVALID_COLUMNS` (a computed column without
`AS`, duplicate names, more than 1000 columns). Keywords are checked on tokens outside strings and comments, so
`'delete'` in a string is fine.

**Defence in depth.** Besides the parser, the SQL only ever runs through the connection's read-only pool (read-only
sessions, `set transaction read only` where the engine has it, the connection's read-only account and statement
timeout), column discovery runs inside a transaction that is always rolled back, with
`easybi.virtual-tables.discovery-timeout-seconds` (default `30`, `EASYBI_VIRTUAL_TABLE_TIMEOUT`) and at most one row,
and queries keep their usual row limit. EasyBI embeds and runs the SQL with its comments blanked out (`run_sql`),
and keeps the text as written for people.

## Queries

`POST /api/query` runs a query definition. Report queries, dashboard tiles and the Ask agent all use the same
format. Every part added after the first version is optional, so older definitions still run unchanged.

```json
{
  "datasetId": 12,
  "dimensions": [{"field": "segment"}, {"field": "order_date", "timeGrain": "MONTH"}],
  "measures": [
    {"field": "revenue"},
    {"field": "revenue", "aggregation": "SUM", "modifier": {"type": "RUNNING_TOTAL", "along": "order_date"}}
  ],
  "filters": [{"field": "order_date", "operator": "BETWEEN", "values": ["2024-01-01", "2024-12-31"]}],
  "having": [{"field": "revenue__sum", "operator": "GT", "values": [1000]}],
  "topN": {"field": "revenue", "n": 5, "direction": "TOP", "partitionBy": [], "others": false},
  "calculatedFields": [{"name": "big", "expression": "[revenue] > 100", "label": "Big order"}],
  "sort": [{"field": "revenue__sum", "direction": "DESC"}],
  "limit": 500
}
```

**Building blocks**

- `dimensions[].timeGrain` is one of `DAY`, `WEEK` (weeks start on Monday), `MONTH`, `QUARTER` or `YEAR`.
- `measures[].aggregation` is one of `SUM`, `AVG`, `MIN`, `MAX`, `COUNT` or `COUNT_DISTINCT`.
  - It defaults to the field's own aggregation.
  - A measure without a field counts rows.
- `filters[].operator` is one of `EQ`, `NEQ`, `IN`, `NOT_IN`, `GT`, `GTE`, `LT`, `LTE`, `BETWEEN`, `CONTAINS`,
  `STARTS_WITH`, `IS_NULL`, `IS_NOT_NULL` or `RELATIVE_DATE`. Values are always bound as parameters.

**Result columns**

- Each result column has `name`, `label`, `role`, `dataType`, `format`, `masked`, `field`, `aggregation`,
  `timeGrain` and `modifier`.
- Column names:
  - A field is named by its name, with `__month` and so on added for a time grain.
  - A measure is `<field>__<aggregation>`, or `row_count` when it counts rows.
  - A measure that uses a calculated aggregate formula takes the formula's name.
  - A modified measure is `<measure column>__<modifier type in lower case>`, for example
    `revenue__sum__running_total`.
- `sort`, `having` and `topN` name result columns, or plain fields.

**Limits:** at most 50 dimensions and measures, 100 filters, 10 sort keys, 50 ad hoc calculated fields, 20 HAVING
conditions, top N of at most 1,000, 12 total groupings, and a row limit from 1 to 10,000 (500 by default).

### Measure modifiers

A modifier computes a value from the aggregated rows (a "table calculation"). It is compiled into a window
function over the grouped result, so row security has already been applied to every row it sees.

| `type` | Value | Options |
|---|---|---|
| `PERCENT_OF_TOTAL` | measure / total of the measure | `partitionBy`: totals per group |
| `RUNNING_TOTAL` | cumulative sum | `along` |
| `RANK`, `DENSE_RANK` | rank (1 = highest) | `partitionBy`, `direction` (`DESC` default, `ASC`) |
| `MOVING_AVERAGE` | average of this row and the previous ones | `along`, `periods` (required, 2–366) |
| `PREVIOUS_PERIOD_VALUE` / `_DIFFERENCE` / `_PERCENT_CHANGE` | value of the previous period, change, % change | `along` |
| `LAST_YEAR_VALUE` / `_DIFFERENCE` / `_PERCENT_CHANGE` | same period last year, change, % change | `along` |

- `along` names the dimension the calculation runs along.
  - It defaults to the query's single date dimension, or to its single dimension if there is only one.
  - If there are several candidates, it is required.
  - The other dimensions form separate groups, for example a running total per segment.
- `partitionBy` lists dimensions of the query.
- Period comparisons need a date dimension, with or without a time grain (without one, each day is a period).
  - They look up the period by date, so a missing month gives NULL rather than the wrong row.
  - "Last year" means 12 months back, or 52 weeks for `WEEK`, so weekdays line up.
- A filter on the date a comparison or moving average runs along does not hide the earlier periods it needs: they
  are read from a look-back aggregate (the same query, row security, other filters and HAVING, with the date
  filters applied to each row's date moved forward by the offset). Only the filtered periods are returned. So with
  a 2026 filter, January 2026 still shows December 2025 as its previous period. Running totals start within the
  filter.
- Modifiers need a numeric measure, except the ranks.
- Percentages come back as fractions (0.25) with format `PERCENT`. Division by zero gives NULL.
- Labels describe the modifier, for example `Revenue (running total)` or `Revenue (% change vs last year)`.

### HAVING

`having` filters the aggregated rows. Allowed operators are `EQ`, `NEQ`, `GT`, `GTE`, `LT`, `LTE`, `BETWEEN`,
`IN`, `NOT_IN`, `IS_NULL` and `IS_NOT_NULL`.

- `field` is either a measure column of the query (`revenue__sum`, or `revenue` for its default aggregation) or
  a field with an `aggregation`. The second form can filter on a measure the query doesn't show, for example
  `{"field": "order_id", "aggregation": "COUNT_DISTINCT", "operator": "GTE", "values": [3]}`. Without a field,
  it counts rows.
- A condition on a plain measure becomes SQL `HAVING`, so it runs **before** modifiers. A percent of total is
  then a share of the rows that remain.
- A condition on a modified measure (for example `revenue__sum__percent_of_total`) runs **after** the modifiers,
  on the final rows. It also runs before top N, so a filtered-out row never takes a top N place.

### Top N and Others

`topN` keeps the first `n` rows by a measure: `field` and `aggregation` work as in `having`.

- `direction`: `TOP` (default, largest first) or `BOTTOM`.
- `partitionBy`: top N within each group, for example the best month per segment. At least one dimension must be
  left out of it.
- Ties are broken by the dimension values, so results are stable. Without `sort`, rows come in rank order.
- `others: true` adds one more row, labelled `Others`, that folds the remaining rows together. This needs exactly
  one dimension and no `partitionBy`.
  - The dimension column becomes text.
  - Sums and counts add up, MIN and MAX keep their meaning, and other measures are NULL (with a warning).
  - Others always sorts last.

### Totals and subtotals (matrix and table totals)

`totals` asks for the measures at coarser groupings besides the rows, for the subtotals and grand totals of a
matrix or a table's total row:

```json
"totals": {"groupings": [[], ["order_date__year"], ["region"], ["region", "order_date__year"]]}
```

- Each grouping lists dimensions of the query, by result column name (`order_date__year`) or field name; `[]` is
  the grand total. At most 12 groupings; an unknown name or too many is a 400 (`NOT_A_DIMENSION` or
  `TOO_MANY_TOTALS`, path `totals.groupings[i]`). Repeated groupings run once, and the grouping of every dimension
  is the rows themselves.
- Every grouping is **the same query at a coarser level**, run through the same secured path as the rows (filters,
  extra and cross-filters, drills, row and column security, query history and audit; one `QUERY_EXECUTED` each). The
  database aggregates each level itself, so totals of averages, distinct counts, ratios and calculated aggregates
  are right: the web app never sums rows.
- Modifiers at a coarser level: a percent of total keeps only the partitions still grouped by (the grand total is
  1); a running total along a dimension that is folded away is the plain total; ranks, moving averages and period
  comparisons without their dimension are null.
- HAVING, top N and sort are not applied to totals. When the query has HAVING or top N, the result warns that totals
  include the groups they leave out.
- The result gets `totals: [{groupedBy: [result column names], rows, truncated}]`. Rows have the main result's
  layout (one cell per column), with null for the dimensions not grouped by and for measures without a value at
  that level. A grouping that fails leaves a warning instead of failing the rows. Without `totals` nothing changes:
  every other visual runs one query.
- `visual.type` is one of TABLE, BAR, COLUMN, LINE, AREA, PIE, DONUT, KPI, STACKED_BAR, SCATTER, COMBO, MATRIX,
  GAUGE, FUNNEL, TREEMAP, WATERFALL, HEATMAP and MAP (`ReportApi.VisualType`; the newer ones and reference lines,
  trend lines and forecasts are drawn by the web app from the same query result, see `frontend/README.md`; nothing
  new is computed on the server).
- `visual.type` `MATRIX` is a pivot table. The web app always sends its groupings (`matrixGroupings` in
  `shared/charts/matrix/matrix-totals.ts`, the same rule as `Subtotals.matrixGroupings`): the grand total and the
  column totals (when on), the row totals across the columns, then each row level's subtotals with and without the
  columns. A MATRIX report saved without `totals` (by the AI or the API) gets these defaults when it runs, with every
  dimension but the last as rows and the last as columns. A TABLE with "Total row" on sends `[[]]`.

### Measures from several one-to-many tables (multi-fact)

A dataset can join two tables one-to-many to the same parent, for example `receivable` and `payable` below
`work_order`. Joined in one statement, every receivable row of a work order would repeat once per payable row and
the other way round, so both sums would be too high (the "chasm trap"). The same happens to a measure on the parent
next to a measure on a child.

- When a measure would be repeated **because another measure's table is joined** (and the dimensions' tables do not
  repeat it), the query is compiled as one
  aggregate per group of measures (a branch). Each branch joins only the tables its measures, the dimensions and the
  filters need, with every table's row policy and column rules applied as usual.
- The branches are stacked with `UNION ALL` and grouped by the dimensions. NULL dimension values match, and a value
  that only one branch has still shows, with NULL for the other measures (0 for counts).
- HAVING, top N and Others, modifiers (including the look-back of period comparisons), sort and limit all run on the
  combined rows. A calculated aggregate formula that mixes branches, such as `SUM([receivable]) - SUM([payable])`,
  is computed from its parts after they are combined.
- Each measure gets the value a query of its own would give, without repeated rows. So an inner-joined table that
  only another measure uses does not restrict it.
- An aggregate is checked against the tables of its own branch: if a dimension or a filter that must be joined still
  repeats it, it keeps the fan-out warning.
- Filters:
  - A filter on the dimensions' tables, or on a table a branch can join without repeating its rows, is applied
    in that branch as usual.
  - A filter on a table that would repeat a branch's rows (a column of another fact, or of a child of the measure's
    table) restricts that branch through `EXISTS`, with the table's row policy applied. Payables are then summed
    over the work orders that have a matching receivable, each payable once: the rows the join would keep, without
    the repeats. Several filters on the same table are one `EXISTS`, so they must hold for the same row, as in a
    join.
  - `EXISTS` drops the rows that have no match. On an outer-joined table, a filter that keeps empty values (`NEQ`,
    `NOT_IN`, `IS_NULL`, a masked column, any calculated field) would keep them in a join, so that table is joined
    instead. The same goes for a filter that reads two tables the branch does not join. The measures such a join
    repeats keep the fan-out warning.
- Nothing changes for a query with one measure table, or whose measures only a dimension or a filter repeats (for
  example a parent measure grouped or filtered by a child column, with no measure on the child): the SQL is the same
  as before, with the fan-out warning.
- A query that uses a FULL join stays one statement and gets a warning saying so.

### Calculated fields in a query

`calculatedFields` defines formulas for this query only, as `{name, expression, label, format}`.

- They are used like fields: as a dimension (row formulas only, and a time grain works on date formulas), as a
  measure, in a filter (row formulas only), and in `having`, `topN` and `sort`.
- Names must not clash with dataset fields or dataset calculated fields.
- A field name is looked up in this order: dataset field, dataset calculated field, query calculated field.
- A calculated field the query defines but doesn't use is checked, but it adds no join or parameter.

### Formula language

Fields are written in square brackets: `[order date]` finds a field by name, or else by its label (ignoring case,
if only one field matches). Text uses single quotes (`'it''s'`). Keywords and function names are not
case-sensitive.

```
formula    = or
or         = and { OR and }
and        = not { AND not }
not        = NOT not | comparison
comparison = additive [ (= | <> | != | < | <= | > | >=) additive | IS [NOT] NULL | [NOT] IN ( formula, ... ) ]
additive   = term { (+ | -) term }
term       = unary { (* | /) unary }
unary      = - unary | primary
primary    = number | 'text' | TRUE | FALSE | NULL | [field] | FUNCTION( args ) | ( formula )
           | CASE [formula] WHEN formula THEN formula ... [ELSE formula] END
```

| Function | Example | Notes |
|---|---|---|
| `+ - * /` | `[price] * [qty]` | `/` always gives a decimal; dividing by 0 gives NULL |
| `= <> < <= > >=`, `AND OR NOT`, `IS [NOT] NULL`, `[NOT] IN` | `[region] IN ('N', 'S') AND [qty] > 0` | Comparisons cannot be chained |
| `IF(cond, then[, else])` | `IF([qty] > 10, 'bulk', 'single')` | |
| `CASE WHEN … THEN … [ELSE …] END` | `CASE [tier] WHEN 'A' THEN 1 ELSE 2 END` | Searched or simple form |
| `COALESCE(a, b, …)`, `NULLIF(a, b)` | `COALESCE([note], 'none')` | |
| `CONCAT(a, b, …)` | `CONCAT([first], ' ', [last])` | Accepts numbers and dates too |
| `UPPER`, `LOWER`, `TRIM`, `LENGTH` | `LENGTH(TRIM([code]))` | `LENGTH` counts characters |
| `LEFT(text, n)`, `RIGHT(text, n)` | `LEFT([sku], 3)` | |
| `YEAR`, `QUARTER`, `MONTH`, `DAY` | `YEAR([order date])` | Return numbers |
| `DATE_TRUNC(unit, date)` | `DATE_TRUNC('quarter', [day])` | Unit: `'day'`, `'week'`, `'month'`, `'quarter'`, `'year'` |
| `DATEDIFF(unit, start, end)` | `DATEDIFF('day', [ordered], [shipped])` | Boundaries crossed (`'week'` = whole days / 7) |
| `TODAY()` | `DATEDIFF('day', [due], TODAY())` | The server's date, bound as a parameter |
| `ROUND(x[, digits])`, `ABS`, `FLOOR`, `CEIL` | `ROUND([price] * 1.2, 2)` | `digits`: a whole number from 0 to 10 |
| `SUM`, `AVG`, `MIN`, `MAX`, `COUNT([x])`, `COUNT()`, `COUNT_DISTINCT` | `SUM([revenue]) / COUNT()` | `COUNT()` counts rows |

**Rules**

- A formula is either row-level or aggregate: every field must be inside an aggregate, or none of them.
  - `SUM([a]) + [b]` fails with `MIXED_AGGREGATION`.
  - Aggregates cannot be nested.
- Text that compares with a date is read as a date: `[day] >= '2024-01-01'`. Write timestamps as
  `'2024-01-01 10:30:00'`.
- Use `IS NULL`, not `= NULL`.
- Calculated fields can use other calculated fields, at most 10 levels deep. Cycles are rejected.
- Size limits: 4,000 characters, 40 levels of nesting, 500 parts, and 1,000 values in `IN`.
- **Security:** a hidden column can't be used at all (403 `FIELD_HIDDEN`). A masked column can only be the direct
  argument of `COUNT` or `COUNT_DISTINCT` (403 `FIELD_MASKED`), so no formula, filter, modifier, HAVING or top N
  can reveal its values.
- **Safety:** formulas never become SQL text. The parser builds a syntax tree, field names resolve only to the
  dataset's columns, and every literal is a bound parameter.

**Engines**

Every function works on PostgreSQL, MySQL/MariaDB and SQL Server.

- **PostgreSQL:** division is `numeric`.
- **MySQL:** division has 4 decimal places beyond the inputs' scale (`div_precision_increment`).
- **SQL Server:**
  - Division is `float`.
  - A condition used as a value becomes `bit` (1/0).
  - Calculated dimensions are grouped through `CROSS APPLY`, because SQL Server can't group by position.
- `DATEDIFF('week', …)` is whole days / 7 on every engine.

### Errors for clients and the AI repair loop

Every query, formula and dataset-formula error is a problem response with a machine-readable `errors` array:

```json
{
  "status": 400, "title": "Bad Request", "detail": "There is no field 'nope'",
  "errors": [{"code": "UNKNOWN_FIELD", "message": "There is no field 'nope'",
              "path": "calculatedFields[0].expression", "field": "bad", "position": 15, "length": 6}]
}
```

- `path` is where the problem is in the request, for example `measures[1].modifier`, `having[0]`, `topN` or
  `calculatedFields[2].expression`.
- `field` is the calculated field whose formula contains the problem. This can be a field that the one in `path`
  refers to.
- `position` and `length` are 0-based character offsets in that formula. They are null outside formulas.

| Code | Status | Meaning |
|---|---|---|
| `SYNTAX_ERROR`, `EMPTY_FORMULA`, `FORMULA_TOO_LONG`, `FORMULA_TOO_COMPLEX` | 400 | The formula's text |
| `UNKNOWN_FIELD`, `UNKNOWN_FUNCTION`, `WRONG_ARGUMENT_COUNT`, `INVALID_ARGUMENT` | 400 | Names and arguments |
| `TYPE_MISMATCH`, `USE_IS_NULL`, `MIXED_AGGREGATION`, `NESTED_AGGREGATE`, `CONSTANT_FORMULA`, `CIRCULAR_REFERENCE` | 400 | Formula meaning |
| `INVALID_NAME`, `NAME_CONFLICT`, `AGGREGATE_AS_DIMENSION`, `AGGREGATE_IN_FILTER`, `INVALID_AGGREGATION`, `INVALID_TIME_GRAIN` | 400 | Using a calculated field |
| `INVALID_MODIFIER`, `MODIFIER_NEEDS_ALONG`, `MODIFIER_NEEDS_TIME_GRAIN`, `NOT_A_DIMENSION`, `NOT_A_MEASURE` | 400 | Modifiers, HAVING, top N |
| `INVALID_TOP_N`, `OPERATOR_NOT_ALLOWED`, `INVALID_FILTER`, `INVALID_FILTER_VALUE`, `INVALID_SORT` | 400 | HAVING, top N, filters, sort |
| `EMPTY_QUERY`, `EMPTY_ITEM`, `MISSING_FIELD`, `DUPLICATE_COLUMN`, `TOO_MANY_ITEMS`, `INVALID_LIMIT` | 400 | Query shape |
| `FIELD_HIDDEN`, `FIELD_MASKED`, `JOIN_KEY_RESTRICTED` | 403 | Column security |
| `SOURCE_CHANGED` | 409 | The source no longer matches the dataset |

### Validate and explain

- `POST /api/query/validate` takes the same body as `/api/query`. It checks the query for the caller and returns
  `{datasetId, columns, warnings, appliedSecurity}` without running anything. Any reader of the dataset can call
  it, and errors are the same as for `/api/query`.
- `POST /api/query/explain` returns
  `{datasetId, dialect, sql, params, columns, warnings, appliedSecurity}`: the exact SQL and the bound
  parameters that `/api/query` would send, with the caller's row security applied.
  - It is only for `PLATFORM_ADMIN`, `DATA_ADMIN` and `BI_DEVELOPER` (403 for anyone else).
  - Each call is audited as `QUERY_EXPLAINED`.
  - It runs nothing.

### Drill, row details and cross-filters

Interactions on reports and dashboards (Power BI style) reuse the report and dashboard run endpoints, so access
checks, row and column security and query history work as for any run. Nothing here is saved.

- **Drill on a date hierarchy.** `POST /api/reports/{id}/run` takes an optional
  `"drill": {"field": "order_date", "timeGrain": "DAY"}`. The report's dimension on `field` must already have a time
  grain; it is grouped by `timeGrain` instead, and sort, modifier (`along`, `partitionBy`) and top N references to
  the old result column (`order_date__month`) follow to the new one (`order_date__day`). The period drilled into is
  sent as ordinary `filters`, `GTE` its first day and `LT` the first day after it (right for dates and timestamps).
  A field that is not a time-grained dimension of the report is a 400.
- **Row details.** `POST /api/reports/{id}/details` with `{filters?, version?, limit?}` returns the rows behind a data
  point: the distinct combinations of every dataset field the caller may see (at most 50; hidden fields are left
  out, masked ones are shown masked), filtered by the report's own filters AND `filters` (the point's values and the
  filters active where it was clicked; filters on fields the dataset lacks are skipped). `limit` defaults to, and is
  capped at, 500; `truncated` says when more rows exist. Identical rows are returned once (the query engine has no
  ungrouped mode, and a query with dimensions only gives distinct rows). Anyone who may run the report may call it,
  so workspace viewers can use it on published reports even when the dataset is still a draft.
- **Dashboard cross-filters and per-tile drills.** `POST /api/dashboards/{id}/run` also takes
  `crossFilters: [{sourceTileId, filters: [Filter]}]` (selections made by clicking data points) and
  `drills: [{tileId, field, timeGrain, filters}]`. A cross-filter's filters are AND-ed onto every report tile except
  its source tile, each filter only where the tile's dataset has a field of that name (the rule dashboard filters
  follow; other tiles skip it silently). A drill applies to its tile only, as the report `drill` above plus its
  filters; a tile that cannot drill fails alone with a 400 tile error. At most 30 cross-filters and 30 drills with
  20 conditions each; field names and operators are checked like dashboard filters (400 otherwise).

### Hierarchies, drill-through and dashboard pages

Migration `V41__hierarchies_and_dashboard_pages.sql` adds `bi_dataset.hierarchies` (jsonb, default `[]`) and the SQL
function `bi_layout_tiles(layout)`, which lists the tiles of a dashboard layout of either shape (used by "dashboards
using this report", tile counts and the graph projection). Stored layouts are not rewritten.

- **Hierarchies on datasets.** `POST/PUT /api/datasets[/{id}]` and `/validate` take
  `"hierarchies": [{"name": "Product", "levels": ["category", "subcategory", "product"]}]` (coarsest first). Rules
  (400 otherwise): at most 20; a name of at most 60 characters, unique ignoring case; 2 to 6 levels, each a field or
  calculated field of the dataset with role DIMENSION, none twice. Leaving `hierarchies` out of an update keeps the
  stored ones; when an edit removes or changes a level's field, the hierarchy is dropped with a warning ("Hierarchy
  'X' was removed: ..."). The dataset detail and the validation answer return `hierarchies`.
- **Drill along a hierarchy.** The report `drill` (and a dashboard `drills[]` entry) is either
  `{"field", "timeGrain"}` (date drill, above) or `{"field", "hierarchy", "level"}`: the report's dimension on `field`
  (without a time grain) is grouped by `level` instead, which must be another level of the same hierarchy that the
  query does not already group by; sort, modifier, top N and totals references follow. Any level may be the target,
  so the client can drill several steps at once and back up. The values drilled into are ordinary `filters` (EQ, or
  IS_NULL), checked and secured like any filter; a level hidden from the caller fails like any hidden field (403).
  Exactly one of `timeGrain` and `hierarchy` + `level` is needed (400 "A drill needs a field and a time grain, or a
  field, a hierarchy and a level"); an unknown hierarchy or a field that is not one of its levels is a 400.
- **Drill-through targets.** A report becomes a target with the visual option
  `"drillThrough": {"fields": ["customer_id", "status"], "keepAllFilters": true}` (1 to 10 distinct fields of its
  dataset or calculated fields; `keepAllFilters` defaults to true; checked on save, 400 otherwise).
  `GET /api/reports/{id}/drillthrough-targets?dashboardId=&version=` lists the targets a point of report `id` can
  open: target reports of the same workspace (at most 100 looked at, sorted by name) whose latest or published
  version the caller may read (unreadable ones are never listed), and whose drill-through fields exist, usable by
  the caller (not hidden; calculated fields of kind ROW), in both the source's and the target's dataset (matched by
  name). Each entry: `{reportId, name, description, datasetId, visualType, fields, keepAllFilters}`. With
  `dashboardId` the source is checked through the dashboard (the report must be one of its tiles; 404 otherwise),
  so share-only users of a dashboard still only see targets they may open themselves. The target is then opened
  with ordinary run filters, which the server checks as always; public embeds have no drill-through.
- **Dashboard pages.** `layout` is now `{"pages": [{"id", "name", "tiles": [...]}]}`. A layout saved before pages
  (`{"tiles": [...]}`) is read everywhere as one page `{"id": "page-1", "name": "Page 1"}` (API, stored versions,
  bundles, share and embed runs); a request may still send `{"tiles"}`. Rules (400 otherwise): 1 to 20 pages, ids
  of `[A-Za-z0-9_-]`, 1 to 60 characters and unique, names 1 to 100 characters; tile ids unique across pages, at
  most 100 tiles in all. `POST /api/dashboards/{id}/run` (and the share and public embed runs) take `pageId`
  (default the first page; an unknown one is a 400) and run that page's tiles only. Dashboard filters apply to every
  page; cross-filters and drills name tiles of the page run. Dashboards built with AI are saved as one page.

## Business glossary

Added by migration `V12__glossary.sql` (package `com.easybi.glossary`). It holds business domains, terms with
synonyms, the mappings of terms to tables, columns, datasets and dataset fields, and the version history of every
term. Everything works with the AI assistant off; only AI drafting needs it.

### Roles

- **Read** (`GET`): every catalog reader: `PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD`, `BI_DEVELOPER`,
  `ANALYST` and `AUDITOR`. `VIEWER` gets `403`.
- **Write, review and approve**: `DATA_STEWARD`, `DATA_ADMIN` and `PLATFORM_ADMIN`. Anyone else gets `403`.
- **Dataset mappings follow dataset access.** Adding a `DATASET` or `DATASET_FIELD` mapping, and the reverse lookup
  of a dataset, need read access to the dataset (`404` otherwise). In term details, mappings to datasets the caller
  cannot read are left out.

### Workflow

A term moves `DRAFT` → `IN_REVIEW` → `APPROVED` → `DEPRECATED`.

| Action | Allowed from | Result |
|---|---|---|
| edit (`PUT`) | `DRAFT`, `IN_REVIEW` | Changed in place; the status stays. |
| edit (`PUT`) | `APPROVED` | Saved as the **pending revision** (status `DRAFT`). The approved text stays live. Editing again replaces the revision and sends it back to `DRAFT`. |
| `submit` | `DRAFT` term, or `DRAFT` revision | The term or revision goes to `IN_REVIEW`. |
| `approve` | `IN_REVIEW` term, or `IN_REVIEW` revision | The term becomes `APPROVED`, or the revision becomes the live text. |
| `reject` (comment required) | `IN_REVIEW` term, or `IN_REVIEW` revision | Back to `DRAFT`; the comment is kept as `reviewComment`. |
| `deprecate` | `APPROVED` | `DEPRECATED`. Synonyms and mappings are kept, a pending revision is dropped, and `replacementTermId` (optional, must be another `APPROVED` term) is kept as `replacement`. |
| `restore` | `DEPRECATED` | Back to `APPROVED`; the replacement is cleared. |
| `DELETE` | `DRAFT` only | Anything else must be deprecated. |
| `DELETE …/revision` | a pending revision | Drops the revision. |

- **Illegal transitions** answer `409` with the term's state in the message.
- **Synonyms and mappings** change directly, in every status except `DEPRECATED` (`409`). Restore the term first.
- **Certification (SEM-14).** `certificationRequested` is the stored flag. `certified` is what consumers use: it is
  true only while the term is `APPROVED`.
- **Versions (SEM-12).** Every change gives the term its next `version` and stores the whole state (content,
  synonyms, mappings, pending revision), the author and the optional `comment`. `PUT` takes an optional
  `expectedVersion`; a stale one answers `409`.
- **AI** may draft a definition and synonyms, but never saves, submits or approves anything.
- **Audit.** Every change is audited:
  - Domains: `GLOSSARY_DOMAIN_CREATED`, `_UPDATED` and `_DELETED`.
  - Terms: `GLOSSARY_TERM_CREATED`, `_UPDATED`, `_DELETED`, `_SUBMITTED`, `_APPROVED`, `_REJECTED`,
    `_DEPRECATED`, `_RESTORED` and `_AI_DRAFTED`.
  - Revisions: `GLOSSARY_TERM_REVISION_SAVED`, `_DISCARDED`, `_SUBMITTED`, `_APPROVED` and `_REJECTED`.
  - Synonyms and mappings: `GLOSSARY_SYNONYM_ADDED`, `GLOSSARY_SYNONYM_REMOVED`, `GLOSSARY_MAPPING_ADDED` and
    `GLOSSARY_MAPPING_REMOVED`.

### Keys and rules

- **Keys.** Domains and terms have a stable `key` (`[a-z][a-z0-9_.-]{0,79}`). It is derived from the name when left
  out (`Net Revenue (EUR)` → `net_revenue_eur`; a taken derived key gets `_2`, `_3` and so on). An explicit key that
  is taken answers `409`, and a key never changes.
- **Names.** Term names are unique, ignoring case, among terms that are not deprecated. Domain names are unique
  among the children of one parent.
- **Limits.**
  - Name: 200 characters (domains 120).
  - Definition: 10,000 characters.
  - Description and comment: 2,000 characters.
  - Synonyms: at most 50 per term, 200 characters each, unique per term (ignoring case).
- **Deleting domains.** A domain with terms or sub-domains cannot be deleted (`409`).

### Mappings and rescans

- **Catalog targets.** Tables and columns are stored by canonical id (`source/schema/table[/column]`) together with
  the catalog id they had. Every read resolves them again. A rescan that re-creates a table's columns (with new
  ids) therefore keeps the mapping, and `targetId` is the current id.
- **Target status.** `targetStatus` is `ACTIVE`, `REMOVED` (the table was marked removed) or `MISSING` (the column
  or dataset field no longer exists).
- **Dataset targets.** Datasets are stored by id, and fields by dataset id plus field name. Deleting a dataset
  deletes its mappings.

### Endpoints

Lists page with `page` and `size` and answer `{"items", "page", "size", "total"}`. Errors use the usual problem
shape.

| Method and path | Body / parameters | Answer |
|---|---|---|
| `GET /api/glossary/domains` | | domains |
| `GET /api/glossary/domains/{id}` | | domain |
| `POST /api/glossary/domains` | `{"key"?, "name", "description"?, "ownerId"?, "parentId"?}` | `201` domain |
| `PUT /api/glossary/domains/{id}` | as above (`key` must be left out or unchanged) | domain |
| `DELETE /api/glossary/domains/{id}` | | `204` |
| `GET /api/glossary/terms` | `status`, `domainId` (includes sub-domains), `q` (name, key and synonyms; word prefixes or approximate), `mappedType`, `mappedId`, `mappedField`, `page`, `size` | page of term summaries |
| `GET /api/glossary/terms/{id}` | | term |
| `POST /api/glossary/terms` | `{"key"?, "name", "definition", "domainId"?, "ownerId"?, "certified"?, "synonyms"?, "comment"?}` | `201` term |
| `PUT /api/glossary/terms/{id}` | `{"name", "definition", "domainId"?, "ownerId"?, "certified"?, "expectedVersion"?, "comment"?}` | term |
| `DELETE /api/glossary/terms/{id}` | | `204` (`DRAFT` only) |
| `DELETE /api/glossary/terms/{id}/revision` | | term |
| `POST /api/glossary/terms/{id}/submit`, `/approve`, `/restore` | `{"comment"?}` (body optional) | term |
| `POST /api/glossary/terms/{id}/reject` | `{"comment"}` | term |
| `POST /api/glossary/terms/{id}/deprecate` | `{"replacementTermId"?, "comment"?}` | term |
| `POST /api/glossary/terms/{id}/synonyms` | `{"synonym"}` | term |
| `DELETE /api/glossary/terms/{id}/synonyms/{synonymId}` | | term |
| `POST /api/glossary/terms/{id}/mappings` | `{"targetType": "TABLE\|COLUMN\|DATASET\|DATASET_FIELD", "targetId", "field"?}` | term |
| `DELETE /api/glossary/terms/{id}/mappings/{mappingId}` | | term |
| `GET /api/glossary/terms/{id}/versions` | | versions, newest first: `{version, changeType, status, comment, author, createdAt, snapshot}` |
| `POST /api/glossary/terms/{id}/ai-draft` | | `{termId, definition, synonyms, model}`; `503` when the assistant is off |
| `GET /api/glossary/mappings` | `type` (`TABLE`, `COLUMN`, `DATASET`, `DATASET_FIELD`), `id`, `field` (DATASET_FIELD) | terms for the object: `[{termId, key, name, definition, status, certified, replacement, mapping}]`. `TABLE` also lists terms on its columns, and `DATASET` those on its fields. |

### What consumers get

- **Catalog search.** `GET /api/catalog/search` also looks for **approved** terms whose name or a synonym occurs in
  the query as whole words (a plural `s`/`es` is allowed). The tables and columns mapped to those terms come
  first, with `matchedTerm: {id, key, name}`. The matched terms are listed in `terms`. Other hits have
  `matchedTerm: null`.
- **Ask.** Approved terms found the same way in a question (at most `max-terms`) change Ask in four ways:
  - Their mapped tables are put first among the candidate tables.
  - Their mapped columns are always among the columns sent, marked `glossaryTerm`.
  - Their mapped datasets rank higher.
  - Their definitions go to the model in a `glossary` data block, capped per definition and in total. Each entry
    is `{term, definition, synonyms, mappedTo}`.

  Without a matching approved term the prompt is exactly as before. Drafts, terms in review and deprecated terms
  are never used.
- **AI drafting** (`ai-draft`, feature `GLOSSARY_DRAFT`) sends only the term's name, current definition, domain,
  synonyms and the names of mapped objects. It never sends data values. It is rate-limited and audited like the
  other AI features.

### Ontology: what a term means

A term can carry a **rule** that says what kind of thing it names and, for numbers and conditions, how to compute
it. Terms can also be linked to each other. Both are optional; a term without them works as before.

- **Kinds.**
  - `CONCEPT`: a thing, such as Customer. The table is optional (its main table).
  - `ATTRIBUTE`: a property of a thing, such as Region. The table is optional.
  - `METRIC`: a number computed over rows. It needs a table and an aggregate formula, such as `SUM([total_amount])`.
    It can also have a row filter (`[status] = 'COMPLETED'`) and a unit.
  - `FILTER`: a condition on each row, such as `[status] = 'OPEN'`. It needs a table.
- **Formulas** use the report formula language, with the table's columns as fields. They are compiled when saved
  (nothing runs): `400` when a metric does not aggregate, or a filter is not a true/false condition on each row.
- **Relations** are `HAS`, `PART_OF`, `IS_A`, `ATTRIBUTE_OF`, `MEASURES` and `RELATED_TO`, from one term to
  another. Self-links and duplicates are refused.
- **Ask.** For an approved matching term, the `glossary` block entry also carries `kind`, plus either
  `rule: {table, measure | condition, onlyRowsWhere?, unit?}` (metric and filter) or `mainTable` (concept and
  attribute), plus `related` (up to 8 phrases such as "Order HAS Order line"). The rule's table becomes a
  candidate table. The model writes the formula into the structured query; the compiler still checks it and
  applies security.
- **Graph.** The `glossary` partition projects approved terms (`BusinessTerm`, property `type` = the kind or
  `TERM`) and their domains (`BusinessDomain`), with the edges `BELONGS_TO_DOMAIN`, `COMPUTED_ON` (term → table),
  `HAS_BUSINESS_TERM` (mapped table or column → term) and one edge per relation. It refreshes within
  `easybi.graph.content-poll-millis` of a change.

| Method and path | Who | Body | Returns |
|---|---|---|---|
| `GET /api/glossary/terms/{id}/ontology` | readers | | `{termId, rule, relations}`; `rule` is `null` when none is set |
| `PUT /api/glossary/terms/{id}/rule` | stewards | `{"kind", "tableId"?, "expression"?, "filter"?, "unit"?}` | `{termId, kind, tableId, table, expression, filter, unit, updatedBy, updatedAt}` |
| `DELETE /api/glossary/terms/{id}/rule` | stewards | | `204`; `404` when there is no rule |
| `POST /api/glossary/rules/check` | stewards | the same body as `PUT …/rule` | `{ok, message, type}`; nothing is saved |
| `POST /api/glossary/terms/{id}/relations` | stewards | `{"toTermId", "relation"}` | `201` with `{id, relation, direction, termId, termKey, termName, termStatus}` |
| `DELETE /api/glossary/relations/{relationId}` | stewards | | `204` |

Rule and relation changes are audited (`GLOSSARY_TERM_RULE_SAVED`, `GLOSSARY_TERM_RULE_REMOVED`,
`GLOSSARY_TERM_RELATED`, `GLOSSARY_TERM_UNRELATED`). In the app, the term page has a **Meaning** tab.

### Properties

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `easybi.glossary.require-different-approver` | `EASYBI_GLOSSARY_REQUIRE_DIFFERENT_APPROVER` | `false` | When true, whoever submitted a term or revision cannot approve it (`403`). |
| `easybi.glossary.ask.max-terms` | `EASYBI_GLOSSARY_ASK_MAX_TERMS` | `5` | Approved terms of a question that Ask uses (0–20). |
| `easybi.glossary.ask.max-definition-chars` | `EASYBI_GLOSSARY_ASK_MAX_DEFINITION_CHARS` | `400` | Characters of one definition sent to the model. |
| `easybi.glossary.ask.max-context-chars` | `EASYBI_GLOSSARY_ASK_MAX_CONTEXT_CHARS` | `2000` | Characters of the whole glossary block, about 500 tokens. Terms that do not fit are left out. |

## Home, conversations, library, spaces, feed and routines

Added by migration `V10__home_library_feed_routines.sql`. Everything here works with the AI assistant off: asking
in a conversation then answers `503`, and feed text is EasyBi's own.

Lists that page take `page` (0-based, at most 10000) and `size` (1–100) and answer
`{"items": [...], "page": 0, "size": 20, "total": 42}`. `q` searches case-insensitively (at most 200 characters).

### Who can see what

- **Conversations, favorites, recents, follows, feed items and routines are private** to the user who owns them.
  Another user, platform administrators included, gets `404` for them.
- The **Library** shows only items the caller may read right now: dashboards and reports at the version the caller
  may open (drafts only for workspace contributors and administrators), published datasets for viewers, the
  caller's own conversations, and spaces they belong to. Favorites and recents of items the caller can no longer
  read are hidden, not deleted (they come back if access does).
- **Routines**: any user who can read a report may create a routine on it. It always runs as its owner, with the
  owner's row and column security; a routine whose owner lost access fails (and turns itself off after repeated
  failures).
- The **insight engine** runs every followed report as the follower. Feed text and numbers come only from that
  user's own query result.
- Conversations store questions and the assistant's drafts (query JSON, visual, explanation), never result rows.
  Follow-up questions send earlier questions and their query JSON to the model, never rows.

### Endpoints

| Method and path | Body / parameters | Answer |
|---|---|---|
| `GET /api/home` | | `displayName`, `greeting` (Good morning/afternoon/evening in `easybi.timezone`), `aiEnabled`, `suggestedQuestions` (≤6, from readable datasets and visible fields), `recentConversations` (≤5), `favorites` (≤8), `recentItems` (≤8), `feedPreview` (≤5), `unreadFeedCount`, `spaces` (≤6, favorites first) |
| `GET /api/conversations` | `q`, `archived` (false), `page`, `size` | page of conversation summaries, newest activity first |
| `GET /api/conversations/{id}` | | conversation with messages |
| `POST /api/conversations` | `{"workspaceId", "question", "datasetId"?, "run"?}` | `201` conversation; the title is the first question (one line, ≤80 characters) |
| `POST /api/conversations/{id}/messages` | `{"question", "datasetId"?, "run"?}`, or `{"clarificationId", "choice", "run"?}` to answer a clarification of this conversation | `200` conversation |
| `PATCH /api/conversations/{id}` | `{"title"?, "archived"?}` | `200` conversation |
| `DELETE /api/conversations/{id}` | | `204` |
| `GET /api/library` | `tab` (`all`, `recent`, `favorites`, `shared`), `type`, `q`, `workspaceId`, `page`, `size` | page of library items |
| `PUT` / `DELETE /api/favorites/{type}/{id}` | type `DASHBOARD`, `REPORT`, `DATASET`, `CONVERSATION`, `SPACE` | `204`; `404` if the item is not readable |
| `GET /api/workspaces` | | adds `color`, `icon`, `memberCount`, `datasetCount`, `reportCount`, `dashboardCount` (counts of what the caller may read), `myRole`, `favorite`, `updatedAt` |
| `GET /api/workspaces/appearance` | | `{"colors": [...], "icons": [...]}` |
| `POST /api/workspaces` | adds optional `color`, `icon` | as before |
| `PUT /api/workspaces/{id}` | `{"name", "description"?, "color"?, "icon"?}` | `204`; workspace administrators only |
| `GET /api/follows` | | followed reports the caller can still read |
| `PUT` / `DELETE /api/follows/reports/{id}` | | `204` |
| `GET /api/feed` | `before` (item id), `limit` (20, ≤100), `unreadOnly` | `{"items": [...], "nextBefore"}` |
| `GET /api/feed/unread-count` | | `{"count"}` |
| `POST /api/feed/{id}/read` | | `204` |
| `POST /api/feed/read-all` | | `{"updated"}` |
| `POST /api/feed/refresh` | | `{"checked", "created"}`; `429` if refreshed less than the minimum interval ago |
| `GET` / `POST /api/routines` | routine request | list / `201` routine |
| `GET` / `PUT` / `DELETE /api/routines/{id}` | routine request | routine / routine / `204` |
| `POST /api/routines/{id}/run` | | the run |
| `GET /api/routines/{id}/runs` | `limit` (50, ≤100) | runs, newest first |

Opening a dashboard, report or dataset (`GET /api/dashboards/{id}`, `/api/reports/{id}`, `/api/datasets/{id}`)
records it in the caller's recents (the last 200 are kept).

### Feed items

- `METRIC_CHANGE`: for a report whose only dimension has a time grain, the last complete period is compared with
  the one before; a change of at least `easybi.feed.change-threshold-pct` makes an item. Other reports are
  compared with the value at the previous check.
- `METRIC_RECORD`: the last complete period is the highest or lowest of at least four periods.
- `ROUTINE_ALERT` (condition met, or routine turned off after failures) and `ROUTINE_DIGEST` (routine without a
  condition).
- `DAILY_BRIEFING`: at most one per user and day, listing that day's updates.
- `KNOWLEDGE_CHANGE`: a metadata scan added, changed or removed tables in a schema in scope (stewards and
  admins only; see [Changes and preparing](#changes-and-preparing)).
- `DELIVERY_FAILED`: a subscription or an alert email did not reach everyone (who was skipped and why), or a
  subscription was paused after repeated failures (see [Export and email delivery](#export-and-email-delivery)).

The same finding never makes a second item. With the assistant on, the body is a short AI narrative
(`aiGenerated: true`); if it is off or fails, EasyBi writes the facts itself.

### Properties

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `easybi.timezone` | `EASYBI_TIMEZONE` | server zone | Zone for greetings, "today", daily jobs and routines without a timezone. |
| `easybi.scheduler.enabled` | `EASYBI_SCHEDULER_ENABLED` | `true` | Turns off every background job (cleanup, insights, routines). |
| `easybi.conversations.retention-days` | `EASYBI_CONVERSATION_RETENTION_DAYS` | `180` | Conversations without activity for longer are deleted. |
| `easybi.conversations.cleanup-cron` | `EASYBI_CONVERSATION_CLEANUP_CRON` | `0 15 3 * * *` | When that cleanup runs. |
| `easybi.feed.insights-cron` | `EASYBI_FEED_INSIGHTS_CRON` | `0 0 6 * * *` | When followed reports are checked. |
| `easybi.feed.change-threshold-pct` | `EASYBI_FEED_CHANGE_THRESHOLD_PCT` | `10` | Smallest change, in percent, worth an item. |
| `easybi.feed.refresh-min-interval-seconds` | `EASYBI_FEED_REFRESH_MIN_INTERVAL_SECONDS` | `300` | Minimum time between manual refreshes per user. |
| `easybi.feed.max-follows-per-user` | `EASYBI_FEED_MAX_FOLLOWS_PER_USER` | `100` | More follows answer `409`. |
| `easybi.feed.retention-days` | `EASYBI_FEED_RETENTION_DAYS` | `90` | Older feed items are deleted. |
| `easybi.feed.cleanup-cron` | `EASYBI_FEED_CLEANUP_CRON` | `0 30 3 * * *` | When that cleanup runs. |
| `easybi.routines.max-per-user` | `EASYBI_ROUTINES_MAX_PER_USER` | `20` | More routines answer `409`. |
| `easybi.routines.max-consecutive-failures` | `EASYBI_ROUTINES_MAX_FAILURES` | `5` | A routine failing this many times in a row is turned off. |
| `easybi.routines.poll-millis` | `EASYBI_ROUTINES_POLL_MILLIS` | `60000` | How often due routines are looked for. |
| `easybi.routines.initial-delay-millis` | `EASYBI_ROUTINES_INITIAL_DELAY_MILLIS` | `60000` | Delay before the first look after startup. |

Due routines are claimed with `FOR UPDATE SKIP LOCKED`, so several instances never run the same routine twice.
The manual feed refresh limit is kept in memory per instance.

## Sharing and embedding

Added by migration `V38__item_shares_and_embed_tokens.sql` (packages `share` and `embed`). Three ways to give
access to one dashboard or report without making someone a workspace member, and one way to show it on another site.

### Sharing one item with a person

There are no groups in EasyBI's identity model, so items are shared with **users** only.

- **VIEW** acts as a workspace viewer for that one item: it opens and runs the published version, nothing else.
- **EDIT** acts as a contributor on that one item (save new versions, see versions, restore). It is offered only to
  members of the item's workspace: a share-only user cannot read the workspace's datasets, so for them an EDIT share
  counts as VIEW (and a member who leaves the workspace falls back to VIEW).
- A share never grants workspace administration: publishing, unpublishing, deleting and duplicating stay with the
  workspace roles. Shares end with the item (cascade) and stop working while the workspace is archived.
- A share-only user can open and run only that item. They do not see the workspace, its datasets or other items
  (`404`, as for anyone else), and the Library lists the item under **Shared with me**.
- A dashboard share runs the dashboard's tiles **only through the dashboard endpoints** (`GET/POST
  /api/dashboards/{id}[/run]`). The tile's report itself (`/api/reports/{id}`, `/run`, `/details`) stays `404`.
- Row and column security always apply **as the viewer**: hidden columns are never sent, masked ones stay masked.
- Item contributors (by workspace role or EDIT share) and workspace administrators manage shares. Every change is
  audited (`ITEM_SHARED`, `ITEM_UNSHARED`).

### Organisation links

An item may have one active link at a time. The token (`ebl_` + 32 random bytes, base64url) is returned **once**,
when the link is created; only its SHA-256 hash is stored. The app puts it in the URL fragment (`/share#<token>`),
so it never reaches a server log or a `Referer`. Any signed-in user who opens it gets a VIEW share tied to the link
(`SHARE_LINK_OPENED`, never the token). Revoking the link deletes those shares; people shared with directly keep
theirs.

### Embedding

- **SECURE** embeds (`/embed/dashboards/{id}`, `/embed/reports/{id}` in the app) show the published version to the
  signed-in viewer through the usual APIs, with their own security. They can be framed by EasyBI itself and the
  sites in `easybi.embed.allowed-origins`.
  - The session cookie is `SameSite=Strict`, so the sign-in reaches the frame only when the embedding page is on
    the **same site** (for example `intranet.example.com` framing `bi.example.com`). On another site the embed shows
    "your browser did not share your sign-in" and an **Open in EasyBI** link. This is deliberate: relaxing the
    cookie to `SameSite=None` would expose every endpoint to cross-site requests.
- **PUBLIC** embeds ("publish to web") use an embed token (`ebe_` + 32 random bytes, base64url) in the iframe URL
  (`/embed/dashboards/{id}?token=...`). The page sends it to the API in the `X-Embed-Token` header, and nginx does
  not log `/embed`. Anonymous viewers see **the published version with the data access of the token's creator**:
  - Only a workspace administrator of the item (or a platform administrator) may create one, only for a published
    item. Each token opens exactly one item.
  - Expiry is required: `expiresInDays` from 1 to `easybi.embed.max-expiry-days` (default
    `easybi.embed.default-expiry-days`). It can be revoked at any time.
  - Checked on every request: the creator must still be enabled and still a workspace administrator of the item
    (or a platform administrator); the item must still be published. Otherwise, and for an unknown, malformed,
    revoked or expired token or another item's id, the answer is the same `404`.
  - Read only: detail and run, with filters, cross-filters, date and hierarchy drill, and dashboard pages
    (`pageId`). The detail answers carry `hierarchies` ({datasetId, name, levels}), each cut before its first level
    the creator cannot see. No drill-through to other reports. No "Show details" (row-level details),
    no SQL and no row-filter text in the answers. Report filters are limited to 50 and to fields the creator can
    see.
  - Rate limited per token (`easybi.embed.public-rate-limit-per-minute`, `429`; kept in memory, one instance).
  - Audited: `EMBED_TOKEN_CREATED`, `EMBED_TOKEN_REVOKED` (with the use count), and each dashboard run as actor
    `embed-token:<id>`. Each request adds to the token's `useCount` and `lastUsedAt`.
  - `easybi.embed.public-enabled=false` refuses creation (`403`) and stops every existing token at once.
  - Optional `allowedOrigins` restrict which sites may frame it (the page's and the API's `frame-ancestors`); none
    means any site.

### Framing (Content-Security-Policy)

The app refuses to be framed everywhere (`X-Frame-Options: DENY`, `frame-ancestors 'none'` on API answers, and
`frame-ancestors 'self'` on the app shell in `deploy/nginx.conf`). Only `/embed/...` is frameable: nginx asks the
backend (`auth_request` to `GET /api/embed/frame-policy` with `X-Original-URI`) and sets the page's
`frame-ancestors` from the answer's `X-Embed-Frame-Ancestors` header:

| Page | `frame-ancestors` |
|---|---|
| `/embed/{dashboards\|reports}/{id}` without a token | `'self'` plus `easybi.embed.allowed-origins` |
| the same with a valid token for that item | the token's allowed origins, or `*` when it has none |
| an invalid token, or any other path | `'none'` |

The policy check never counts a use. The public API answers carry their own `Content-Security-Policy: default-src
'none'; frame-ancestors ...`, `Cache-Control: no-store` and `Referrer-Policy: no-referrer`.

### Endpoints

| Method and path | Body / parameters | Answer |
|---|---|---|
| `GET /api/shares/with-me` | | items shared with the caller (≤500), newest first |
| `GET /api/shares/{type}/{id}` | type `dashboards` or `reports` | `{"itemType", "itemId", "people": [...], "link"}`; contributors of the item |
| `PUT /api/shares/{type}/{id}/users/{userId}` | `{"level": "VIEW\|EDIT"}` | `204`; `400` for yourself or EDIT for a non-member, `404` for an unknown or disabled user |
| `DELETE /api/shares/{type}/{id}/users/{userId}` | | `204`; `404` if there is no share |
| `POST /api/shares/{type}/{id}/link` | | `201` `{"id", "token", "createdAt"}` (the token only here); `409` if a link is active |
| `DELETE /api/shares/{type}/{id}/link` | | `204`; `404` if there is none |
| `POST /api/shares/redeem` | `{"token"}` | `{"itemType", "itemId"}`; `404` for a bad or revoked token |
| `GET /api/embed/config` | | `{"publicEnabled", "allowedOrigins", "defaultExpiryDays", "maxExpiryDays"}` |
| `GET /api/embed/tokens` | `type` and `id` (workspace administrators), or neither (platform administrators: every token) | token views (never the token) |
| `POST /api/embed/tokens` | `{"itemType", "itemId", "label"?, "expiresInDays"?, "allowedOrigins"?}` | `201` `{"view", "token"}` (the token only here); `409` if the item is not published |
| `DELETE /api/embed/tokens/{id}` | | `204` (idempotent); platform or the item's workspace administrators, else `404` |
| `GET /api/embed/public/dashboards/{id}` | header `X-Embed-Token`; no session | layout, filters, tile reports, filterable fields |
| `POST /api/embed/public/dashboards/{id}/run` | dashboard run request (always the published version) | dashboard run |
| `GET /api/embed/public/reports/{id}` | header `X-Embed-Token` | report, fields |
| `POST /api/embed/public/reports/{id}/run` | `{"filters"?, "drill"?}` | query result |
| `GET /api/embed/frame-policy` | header `X-Original-URI` (nginx only) | `204` with `X-Embed-Frame-Ancestors` |

The public endpoints run in their own stateless security chain: no session is created or read there, and an embed
token opens no other endpoint (`401`).

## Export and email delivery

Reports and dashboards can be downloaded as Excel, and sent by email on a schedule (subscriptions) or when a
routine's condition holds (alert emails). Everything is computed **as the person who receives it**: their row
policies, hidden and masked columns. Exports and emails carry no data the person could not see on screen.

### Excel export

| Method | Path | Body | Answer |
|---|---|---|---|
| POST | `/api/reports/{id}/export.xlsx` | the report run request (`filters`, `version`, `drill`) | the workbook |
| POST | `/api/dashboards/{id}/export.xlsx` | the dashboard run request (`filters`, `version`, `crossFilters`, `drills`) plus optional `tileId` | the workbook |

- The workbook starts with an **About** sheet: the report or dashboard, version, export time, who exported it, every
  filter, selection and drill applied, and one line per sheet (rows, "capped", or why it was not exported).
- A report gives one data sheet; a dashboard one sheet per report tile (text tiles are skipped), in layout order.
  Sheet names are the tile titles made safe for Excel (at most 31 characters, no `[]:*?/\`) and unique ("Orders",
  "Orders (2)"). `tileId` exports that tile only (404 for a text tile or an unknown id).
- Cells are typed: numbers as numbers (`#,##0` or `#,##0.00##`), dates and timestamps as Excel dates, booleans as
  booleans, masked values as text. The header row is styled, frozen and filterable; columns are sized to the data.
- Security is exactly as running: a report that uses a field hidden from the caller answers 403 (on a dashboard the
  tile's sheet says it could not be exported, and no value is written). Readers who cannot open the item get 404.
- Rows are capped by `easybi.export.max-rows` (the report's own limit applies if smaller). When more rows exist,
  the sheet ends with "Only the first N rows are included; more rows exist. Add filters to export the rest."
- Streaming (Apache POI SXSSF), so large exports keep memory low. `Cache-Control: no-store`.
- Every export is audited (`REPORT_EXPORTED`, `DASHBOARD_EXPORTED` with rows, sheets and whether it was capped).

PDF, PNG and print are made in the browser from what is on screen (see the frontend README).

### Email (SMTP) settings

Email is off until an SMTP host is set. The environment gives the defaults (`EASYBI_MAIL_*`); a platform
administrator can override them under **Admin → Email settings**, stored in one row of `mail_setting` with the
password encrypted with `EASYBI_SECRET_KEY` (AES-GCM).

| Method | Path | Who | What |
|---|---|---|---|
| GET | `/api/mail/status` | everyone | `{ enabled }`, so screens can say email is off |
| GET | `/api/admin/mail/settings` | PLATFORM_ADMIN | each field (saved value, environment value, source), password state, what applies now |
| PUT | `/api/admin/mail/settings` | PLATFORM_ADMIN | replace the saved settings; blank fields use the environment |
| POST | `/api/admin/mail/settings/reset` | PLATFORM_ADMIN | forget the saved settings |
| POST | `/api/admin/mail/settings/test` | PLATFORM_ADMIN | send one email to the administrator's own address; `{ ok, to, millis, message }` |
| PUT | `/api/admin/users/{id}/email` | PLATFORM_ADMIN | set (or with `null` clear) the address EasyBI emails a user at |

- The password is never returned (`passwordSet`, `source` UI / ENVIRONMENT / NONE). A blank password keeps the
  saved one; `passwordAction` `CLEAR` uses none, `ENVIRONMENT` goes back to the environment's.
- A saved password is only sent to the host and port it was entered for: changing either needs it typed again
  (400), so an administrator cannot send a password they cannot read to a server of their choosing.
- TLS is `NONE`, `STARTTLS` (default; port 587) or `SSL` (port 465). Timeouts are 15 seconds.
- A user's address is `app_user.email` when set, else the identity provider's `email` claim. Addresses are never
  shown in API answers (`hasEmail` only).
- Saves, resets, tests and address changes are audited (field names only, never the password).

### Subscriptions

A subscription emails a report or dashboard on a schedule: `HOURLY` (at a minute), `DAILY`, `WEEKLY` (a day) or
`MONTHLY` (a day 1–31; the last day in shorter months), at a time in an IANA time zone.

| Method | Path | What |
|---|---|---|
| GET | `/api/subscriptions` | the caller's own subscriptions and those they receive (`owned`) |
| GET | `/api/subscriptions/{id}` | owner or recipient, else 404 |
| POST | `/api/subscriptions` | `{ name, itemType: REPORT/DASHBOARD, itemId, schedule, recipientIds, attachExcel, enabled }` |
| PUT | `/api/subscriptions/{id}` | owner only; the item cannot change |
| POST | `/api/subscriptions/{id}/pause`, `/resume` | owner only |
| DELETE | `/api/subscriptions/{id}` | owner only |
| DELETE | `/api/subscriptions/{id}/recipients/me` | a recipient leaves |
| POST | `/api/subscriptions/{id}/send` | owner: send now (paused or not); returns the run |
| GET | `/api/subscriptions/{id}/runs?limit=` | owner: the last runs (1–100), with one line per recipient |

- Recipients are EasyBI users only, and each must be able to open the item (400 names who cannot). Anyone may
  subscribe themselves; adding other people needs edit rights on the item's workspace (owner, editor, workspace
  admin; 403 otherwise). Default recipients: the caller.
- **Each recipient's email is made with their own security**: their own run of the item, never the owner's data.
  The HTML body has the name, KPI values, up to 20 rows per table, the filters and a link to the item
  (`easybi.public-url`); with `attachExcel` the same workbook as an export, made as the recipient.
- A recipient who is disabled, has no address, or can no longer open the item is skipped. A run is `SUCCESS`
  (everyone), `PARTIAL` or `FAILED`; anything but SUCCESS gives the owner a `DELIVERY_FAILED` feed item listing who
  was skipped and why. After `easybi.subscriptions.max-consecutive-failures` failed runs in a row the subscription
  is paused and the owner is told. With email off, runs fail with "Email is off".
- Due subscriptions are claimed with `FOR UPDATE SKIP LOCKED`; 100 runs are kept per subscription. Created,
  updated, paused, resumed, deleted, unsubscribed and sent are audited.

### Alert emails (routines)

A routine with a condition can also email the alert: `email: true` and `recipientIds` on the routine (default:
the owner; adding others needs edit rights on the report's workspace; at most `easybi.routines.max-recipients`).
On every run, each recipient's condition is checked **on their own result** of the report, with their own last
value for change conditions, and only those for whom it holds are emailed, with their own value. Nobody learns
anything from another person's data. Recipients who cannot read the report (or have no address) are skipped and
the owner gets a `DELIVERY_FAILED` feed item. The run records `emailsSent` and an `emailNote`
("2 emailed, 1 not alerted (condition not met on their data), 1 skipped: ana: cannot read the report"). Email
without a condition is refused (400).

### Properties

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `easybi.embed.public-enabled` | `EASYBI_EMBED_PUBLIC_ENABLED` | `true` | Public embeds on or off (off stops existing tokens too). |
| `easybi.embed.allowed-origins` | `EASYBI_EMBED_ALLOWED_ORIGINS` | (none) | Sites, besides EasyBI, that may frame SECURE embeds (`https://host[:port]`, `https://*.example.com`; space or comma separated, at most 20). |
| `easybi.embed.public-rate-limit-per-minute` | `EASYBI_EMBED_RATE_LIMIT_PER_MINUTE` | `120` | Requests per token per minute. |
| `easybi.embed.default-expiry-days` | `EASYBI_EMBED_DEFAULT_EXPIRY_DAYS` | `30` | Expiry when none is given. |
| `easybi.embed.max-expiry-days` | `EASYBI_EMBED_MAX_EXPIRY_DAYS` | `365` | Longest allowed expiry. |
| `easybi.export.max-rows` | `EASYBI_EXPORT_MAX_ROWS` | `100000` | Most rows per sheet in an Excel export (1 to 1,000,000). |
| `easybi.mail.host` | `EASYBI_MAIL_HOST` | blank | SMTP host; blank = email off (unless set in the app). |
| `easybi.mail.port` | `EASYBI_MAIL_PORT` | blank (587, or 465 for SSL) | SMTP port. |
| `easybi.mail.username` | `EASYBI_MAIL_USERNAME` | blank | SMTP login; blank = no login. |
| `easybi.mail.password` | `EASYBI_MAIL_PASSWORD` | blank | SMTP password. Never logged or returned. |
| `easybi.mail.from` | `EASYBI_MAIL_FROM` | the username if it is an address, else `noreply@easybi.local` | Sender address (shown as "EasyBI"). |
| `easybi.mail.tls` | `EASYBI_MAIL_TLS` | `STARTTLS` | `NONE`, `STARTTLS` or `SSL`. |
| `easybi.public-url` | `EASYBI_PUBLIC_URL` | `EASYBI_APP_URL` | Base of links in emails; no link when blank. |
| `easybi.subscriptions.max-per-user` | `EASYBI_SUBSCRIPTIONS_MAX_PER_USER` | `20` | More subscriptions answer `409`. |
| `easybi.subscriptions.max-recipients` | `EASYBI_SUBSCRIPTIONS_MAX_RECIPIENTS` | `50` | Most recipients per subscription. |
| `easybi.subscriptions.max-consecutive-failures` | `EASYBI_SUBSCRIPTIONS_MAX_FAILURES` | `5` | Failed runs in a row before a subscription is paused. |
| `easybi.subscriptions.poll-millis` | `EASYBI_SUBSCRIPTIONS_POLL_MILLIS` | `60000` | How often due subscriptions are looked for. |
| `easybi.subscriptions.initial-delay-millis` | `EASYBI_SUBSCRIPTIONS_INITIAL_DELAY_MILLIS` | `60000` | Delay before the first look after startup. |
| `easybi.routines.max-recipients` | `EASYBI_ROUTINES_MAX_RECIPIENTS` | `20` | Most alert email recipients per routine. |

### Development setup

The root `docker-compose.yml` has a **Mailpit** container that catches every email locally (nothing leaves the
laptop): SMTP on `127.0.0.1:51025`, inbox at http://localhost:58025. The `dev` profile points EasyBI at it
(`localhost:51025`, no TLS, from `easybi@easybi.local`). Start it with `docker compose up -d mailpit`. Users need an
address before they get anything: set one under Admin → Users → Email, or use OIDC accounts with an email claim.
On the server there is no mail container; set `EASYBI_MAIL_*` in `deploy/.env` or use Admin → Email settings.

Tests use GreenMail (an in-process SMTP server) and parse the workbooks with Apache POI.

## Data sources (connections)

Every data source is a **connection** (`/api/connections`, platform and data administrators only). Its `key`
(`[a-z][a-z0-9_]{0,39}`, derived from the name when not given) is the first segment of every canonical id
(`key/schema/table/column`). The source configured with `easybi.source.*` is registered at startup as the
connection with key `easybi.source.id` (origin `PROPERTIES`: only its name and status can change through the API;
its catalog is kept as it was). Without `easybi.source.url` the application starts without it.

| Type | Category | Capabilities | How data is read |
|---|---|---|---|
| `POSTGRESQL` | DATABASE | LIVE_QUERY | Live queries on a small read-only pool |
| `MYSQL` (also MariaDB, `serverFlavor`) | DATABASE | LIVE_QUERY | Live queries, MySQL Connector/J |
| `SQLSERVER` (also Azure SQL) | DATABASE | LIVE_QUERY | Live queries, Microsoft JDBC driver |
| `ORACLE` | DATABASE | LIVE_QUERY | Live queries, Oracle JDBC thin driver (`ojdbc11`) |
| `REDSHIFT` | DATABASE | LIVE_QUERY | Live queries, Amazon Redshift JDBC driver |
| `SNOWFLAKE` | DATABASE | LIVE_QUERY | Live queries, Snowflake JDBC driver |
| `BIGQUERY` | DATABASE | IMPORT, REFRESH_SCHEDULE | Read over the BigQuery REST API, loaded into the managed data store |
| `ATHENA` | DATABASE | IMPORT, REFRESH_SCHEDULE | Read with the AWS SDK (Athena API), loaded into the managed data store |
| `GOOGLE_SHEETS` | ONLINE | IMPORT, REFRESH_SCHEDULE | One tab per table, loaded into the managed data store |
| `CSV` | FILE | IMPORT | Uploaded, loaded into the managed data store |
| `EXCEL` (.xlsx) | FILE | IMPORT | Uploaded, loaded into the managed data store |
| `REST_API` (JSON) | ONLINE | IMPORT, REFRESH_SCHEDULE | Fetched, loaded into the managed data store |

`GET /api/connections/types` describes each type's settings (`fields`) and the per-table settings of imports
(`tableFields`) as `{name, label, kind, required, defaultValue, help, options, secret, showWhen, advanced, min,
max}`; `kind` is `text`, `textarea`, `number`, `password`, `select`, `boolean`, `list`, `keyvalue` or `file`.

### Settings per type

- **POSTGRESQL**: `host`, `port` (5432), `database`, `username`, `password` (secret), `sslMode`
  (`disable` .. `verify-full`, default `prefer`).
- **MYSQL**: `serverFlavor` (`MYSQL`/`MARIADB`), `host`, `port` (3306), `database` (also the only schema scanned
  unless `includeSchemas` is set), `username`, `password`, `sslMode` (`DISABLED`, `PREFERRED`, `REQUIRED`,
  `VERIFY_CA`, `VERIFY_IDENTITY`), `allowPublicKeyRetrieval`. `LOAD DATA LOCAL` and multi-statements are off.
- **SQLSERVER**: `host`, `port` (1433), `database`, `username`, `password`, `encrypt` (`true`/`false`/`strict`),
  `trustServerCertificate`. Sessions use `applicationIntent=ReadOnly`.
- **ORACLE**: `host`, `port` (1521), `connectBy` (`SERVICE_NAME` + `serviceName`, or `SID` + `sid`), `username`,
  `password`, `protocol` (`TCP`, or `TCPS` when the JVM trusts the server certificate). See "More database engines".
- **REDSHIFT**: `host` (the cluster or workgroup endpoint), `port` (5439), `database` (`dev`), `username`,
  `password`, `sslMode` (`verify-ca` default, `verify-full`, `disable`).
- **SNOWFLAKE**: `account` (`myorg-myaccount`; a pasted `….snowflakecomputing.com` host is accepted), `warehouse`,
  `database`, `schema` (without `includeSchemas`, only this schema is scanned), `role`, `username`, `authType`
  (`PASSWORD` + `password`, or `KEY_PAIR` + `privateKey` PKCS#8 PEM and optional `privateKeyPassphrase`; all
  secrets).
- Every database also has `includeSchemas`, `excludeSchemas` (SQL LIKE patterns), `maxConnections` (4, 1–32) and
  `statementTimeoutSeconds` (120, 1–3600).
- **BIGQUERY** connection: `projectId` (runs and pays for queries), `location` (`US`, `EU`, `europe-west2` …),
  `serviceAccountKey` (the JSON key file, secret), `maxGbBilled` (10), `timeoutSeconds` (300). Tables: `dataset`,
  `table` (table or view), `project` (the data's project, default the connection's), `maxRows` (1,000,000).
- **ATHENA** connection: `region`, `workgroup` (`primary`), `outputLocation` (`s3://bucket/prefix/`, optional when
  the workgroup sets one), `catalog` (`AwsDataCatalog`), `credentials` (`ACCESS_KEY` + `accessKeyId` and
  `secretAccessKey` (secret), or `DEFAULT_CHAIN`, see below), `timeoutSeconds` (300). Tables: `database`, `table`,
  `maxRows` (1,000,000).
- **GOOGLE_SHEETS** connection: `spreadsheetUrl` (a `https://docs.google.com/spreadsheets/d/<id>/…` URL or the
  bare id; a `gid` in it picks the default tab), `access` (`LINK` for sheets shared with "anyone with the link", or
  `SERVICE_ACCOUNT` + `serviceAccountKey`, secret), `timeoutSeconds` (60). Tables: `sheet` (tab name), `gid` (tab
  id), `hasHeader`.
- **CSV** tables: `delimiter` (`auto`, `,`, `;`, tab, `|`), `hasHeader`, `encoding` (UTF-8, UTF-16,
  ISO-8859-1, windows-1252, windows-1251; a BOM wins), `quoteChar`, `decimalSeparator` (`.`/`,`), `dateFormats`
  (Java patterns tried in order), `skipRows`, `invalidValues` (`FAIL` or `NULL`).
- **EXCEL** tables: `sheet` (default: first), `hasHeader`, `range` (`B3:H200`, `B3:H`, `B3`), `dateFormats`,
  `invalidValues`. Only `.xlsx` (Excel 2007+) is supported; an `.xls` upload is refused with a message to save it
  as `.xlsx` or `.csv`. Workbooks are read with POI's streaming reader and zip-bomb limits (inflate ratio ≥ 1 %,
  entries ≤ 1 GB).
- **REST_API** connection: `baseUrl`, `authType` (`NONE`, `BEARER` + `token`, `BASIC` + `username`/`password`,
  `API_KEY` + `apiKeyName`/`apiKeyPlacement` `HEADER`|`QUERY`/`apiKey`), `headers`, `timeoutSeconds` (30),
  `maxPages` (100). Tables: `path`, `method` (`GET`/`POST` + JSON `body`), `queryParams`, `recordsPath`
  (JSONPath, default `$`), `pagination` (`NONE`, `PAGE_NUMBER` with `pageParam`/`startPage`/`pageSizeParam`,
  `OFFSET_LIMIT` with `offsetParam`/`limitParam`/`pageSize`, `CURSOR` with `cursorPath`/`cursorParam`,
  `LINK_HEADER`). Nested objects are flattened (`customer.name` → column `customer_name`); arrays are stored as
  JSON text. Columns are inferred from the first page; later new keys are ignored.

### Secrets

Passwords, tokens and API keys are encrypted with AES-256-GCM (random IV, the connection key as associated data)
using `EASYBI_SECRET_KEY` (base64 of 32 bytes: `openssl rand -base64 32`). Each stored value records the key id
(first 16 hex characters of the key's SHA-256), so a rotation can re-encrypt later. Startup fails with a clear
message when connections have secrets and no key, or a different key, is configured. Secrets are write-only: no
API returns them (responses show `secretsSet: {"password": true}`), they are never logged, and audit events list
only the names of changed secrets. On update, leave a secret out to keep it, or list it in `clearSecrets`.

### Live databases

Each connection gets its own lazy Hikari pool (read-only sessions, statement timeout, `maxConnections`), closed
when the connection is updated, disabled or deleted. Queries are generated per SQL dialect (quoting, `LIMIT` or
`TOP`, case-insensitive `CONTAINS`/`STARTS_WITH` with escaped wildcards, time grains with Monday weeks, relative
dates, masking, boolean literals, emulated `NULLS LAST`, typed parameters). Row and column security is applied
the same way on every engine. All tables of a dataset must come from one connection (400 otherwise); tables
of the managed data store (CSV, Excel, API imports and database copies) may be mixed in one dataset.

Tests: PostgreSQL, MySQL 8.4 and MariaDB 11 run in Testcontainers on every `verify`. The SQL Server image is
x86-64 only, so `SqlServerConnectorIT` runs only with `-Deasybi.it.sqlserver=true` (on x86-64 CI); the SQL it
generates is unit-tested (`DialectSqlTest`) on every build. Oracle, Redshift and Snowflake are unit-tested only
(see "More database engines").

### More database engines (Oracle, Redshift, Snowflake, BigQuery, Athena)

**None of these five engines has been tested against a real server by EasyBI yet.** Their SQL is unit-tested with
exact strings (`NewDialectsSqlTest`, plus Oracle and multi-fact cases in `AnalyticCompilerTest` and
`MultiFactCompilerTest`), their settings in `NewConnectorsTest`, the BigQuery reader against a local HTTP stub and
the Athena reader with a fake client. Try each one on a test account before relying on it.

| Engine | Mode | Driver (licence) | Catalog | Notes |
|---|---|---|---|---|
| Oracle 12.2+ | Live | `com.oracle.database.jdbc:ojdbc11` 23.26 (Oracle Free Use Terms and Conditions, redistributable) | `ALL_USERS` (not Oracle-maintained), `ALL_TABLES`, `ALL_VIEWS`, `ALL_TAB_COLUMNS`, `ALL_COL_COMMENTS`, `ALL_CONSTRAINTS`, `ALL_INDEXES`; view lineage from `ALL_DEPENDENCIES` | No `AS` before table aliases, `FETCH FIRST n ROWS ONLY`, `TRUNC(x, 'IW'/'MM'/'Q'/'YYYY')` grains, `||`, booleans as `1`/`0`, grouping by a formula through `CROSS APPLY (… FROM dual)`. Sessions run `SET TRANSACTION READ ONLY`. Check constraints and column defaults are not read. Optional `OracleConnectorIT` runs only with `-Dit.oracle=true` against a server you provide (`it.oracle.host`, `.port`, `.service`, `.user`, `.password`, `.schema`, `.table`, `.dateColumn`); no image is pulled. |
| Amazon Redshift | Live | `com.amazon.redshift:redshift-jdbc42` 2.3 (Apache-2.0; its optional AWS SDK dependencies are not included, so IAM sign-in is not available, only user and password) | `pg_namespace`, `svv_tables`, `svv_columns`, `pg_views`, `svv_table_info` (row estimate, size), `information_schema` keys | PostgreSQL-like SQL with `DATEADD`/`DATEDIFF`, `LEN`, `ILIKE`. Keys are informational in Redshift (not enforced); for a foreign key on several columns the referenced columns are listed by name, so their pairing may be wrong (single-column keys are exact). No view lineage. Read-only by the account's grants (no read-only transaction mode). |
| Snowflake | Live | `net.snowflake:snowflake-jdbc` 4.4 (Apache-2.0; a self-contained jar of about 99 MB, which grows the backend image by as much) | `INFORMATION_SCHEMA` schemata, tables, views and columns; keys from `SHOW PRIMARY/UNIQUE/IMPORTED KEYS IN DATABASE` (left out when the role may not run them) | Result format JSON (no Arrow), `QUERY_TAG=easybi`, `STATEMENT_TIMEOUT_IN_SECONDS` from the query timeout. Key pair: `SNOWFLAKE_JWT` with the PEM key (passed base64 encoded, `private_key_base64`). No view lineage. Read-only by the role's grants. Unquoted schema names are upper case. |
| Google BigQuery | Import | none: the REST API v2 is called directly, with a service-account token signed by EasyBI (RS256) | The imported tables, like other imports | A table is read with `tabledata.list` (no query, no cost); a view (or materialized/external table) with one `jobs.query` of `select * from \`project\`.\`dataset\`.\`table\` limit n` that EasyBI writes, capped by `maximumBytesBilled` = `maxGbBilled`, labelled `source=easybi`. No SQL typed by a person is sent. Timestamps are stored as UTC, nested and repeated fields as JSON text. The service account needs `roles/bigquery.dataViewer` on the data and `roles/bigquery.jobUser` on `projectId` (views only). |
| Amazon Athena | Import | `software.amazon.awssdk:athena` + `url-connection-client` 2.60 (Apache-2.0; the Netty and Apache HTTP clients are excluded). The Athena JDBC 3 driver is not on Maven Central. | The imported tables | One `SELECT * FROM "database"."table" LIMIT n` (Trino SQL) per load, started in the workgroup, polled, read page by page; stopped when the timeout passes. Athena writes the result to S3, the only thing a read creates (and what it bills). The access key needs `athena:StartQueryExecution`, `GetQueryExecution`, `GetQueryResults`, `StopQueryExecution`, `GetWorkGroup`, Glue read access (`glue:GetTable`, `GetDatabase`, `GetPartitions`), `s3:GetObject`/`ListBucket` on the data and `s3:PutObject`/`GetObject` on the result location. |

Why BigQuery and Athena are imported: EasyBI's live query path runs SQL over JDBC with a pooled connection, and
neither engine has a JDBC driver on Maven Central under a licence the image can ship. Their tables are copied into
the managed data store (on demand or on a schedule, like API tables) and then queried with full row and column
security; their dialects (`BigQueryDialect`, `TrinoDialect`) write the SELECTs that read them and are ready for a
live mode later.

**AWS identity (security decision):** `credentials: DEFAULT_CHAIN` would let any connection administrator query
Athena with the server's own AWS identity (instance profile, environment variables). It is refused unless
`easybi.connectors.athena.allow-default-credentials=true`; use an access key of a user that may only read the
data.

**Google Sheets:** sheets shared with "anyone with the link" are read from the CSV export
(`https://docs.google.com/spreadsheets/d/<id>/export?format=csv&gid=<gid>`); private sheets need a service account
the sheet is shared with (Sheets API v4, scope `spreadsheets.readonly`, values unformatted, dates as shown). The
first row is the header unless `hasHeader` is false (blank names become `column_<n>`, repeats `name_2`); empty
rows are skipped. Only `docs.google.com`, `sheets.googleapis.com`, `bigquery.googleapis.com` and
`oauth2.googleapis.com` are called (fixed in code, never taken from a setting or from the key file's `token_uri`);
redirects are followed only to those hosts or to `https://*.googleusercontent.com` (where the export is served),
without the `Authorization` header on another host. Answers are capped at `easybi.connectors.api.max-response-mb`.
Tested against a local HTTP stub (`SheetsReaderTest`), not against Google.

### Imported sources and the managed data store

CSV, Excel and API data is loaded into the **managed data store**, a PostgreSQL database EasyBi owns
(`easybi.datastore.url`), one schema `conn_<key>` per connection. A load streams rows with `COPY` into a new
table and swaps it in within one transaction, so readers see the old or the new data and a failed load changes
nothing. Queries on imported data use a separate read-only pool (optionally a separate account,
`easybi.datastore.read-username`, granted `SELECT` after each load, and at startup on every table imported before).
**Custom SQL tables on imported data need that separate account, and it must not be a superuser** (nor a member of
`pg_read_all_data`, `pg_read_server_files` or `pg_execute_server_program`): custom SQL runs as written, so as a
superuser it could read password hashes or server files. Until then they are refused with 409, at save and at
query time. The server stack (`deploy.sh`) creates `easybi_reader` for this. For local dev, create it once in the
store database and set `EASYBI_DATASTORE_READ_USERNAME` / `_PASSWORD`:
`create role easybi_reader login password '…'; grant connect on database easybi_data to easybi_reader;`.
After a successful load the connection's
catalog is rescanned. Uploaded files live in `easybi.connectors.files.temp-dir` only until imported (or
`upload-ttl-minutes`); originals are never kept and leftovers are deleted at startup.

Upload flow: `POST /api/connections/{id}/files` (multipart part `file`) → `{uploadId, fileName, sizeBytes, sheets,
preview: {columns: [{name, sourceName, type, format, nullable}], rows, detected}, previewError}` →
optionally `POST .../files/{uploadId}/preview {options}` → `POST .../files/{uploadId}/import {tableName,
options, columns: [{sourceName, name, type, format, skip}]}` → `202` run. Column types: `INTEGER`, `NUMBER`,
`DATE`, `TIMESTAMP`, `BOOLEAN`, `TEXT`. Uploading again under the same `tableName` replaces the table.

APIs: `POST /{id}/api-preview {request}` and `POST /{id}/api-import {tableName, request, columns, schedule}`; the
same two endpoints import Google Sheets, BigQuery and Athena tables (`request` holds the type's `tableFields`; a
preview reads at most 1,000 rows). Their tables' `sourceKind` is `REST_API`, `GOOGLE_SHEETS`, `BIGQUERY` or `ATHENA`.
Refresh schedules (`GET`/`PUT /{id}/tables/{table}/schedule` with `{frequency: MANUAL|HOURLY|DAILY|WEEKLY, time:
"HH:mm", day: "MONDAY"}`, in `easybi.timezone`) apply to these tables. Due refreshes are claimed with
`FOR UPDATE SKIP LOCKED`, every load is recorded (`GET /{id}/runs`, `GET /{id}/runs/{runId}`), and a failed
refresh adds a `DATA_REFRESH_FAILED` item to the table owner's feed. `POST /{id}/tables/{table}/refresh` reloads
an API table now; `DELETE /{id}/tables/{table}[?force=true]` drops it (409 while datasets use it).

### Import mode (copies of live database tables)

An administrator (`PLATFORM_ADMIN`, `DATA_ADMIN`) can copy chosen tables of a live PostgreSQL, MySQL/MariaDB, SQL
Server, Oracle, Redshift or Snowflake connection into the managed data store, to join them with CSV, Excel and API data or to take load off the
source. The copies belong to a **companion connection** of type `DATABASE_COPY` that EasyBI creates on the first
copy (name `<connection name> (copy)`, its own key, schema `conn_<key>`); it is not offered under Get data
(`POST /api/connections` with that type answers `400`). Its tables are catalogued and queried like other imports.

| Method and path | Notes |
|---|---|
| `GET /api/connections/{id}/copy` | `{connectionId, copyConnectionId, copyConnectionKey, tables: [{tableName, sourceTableId, sourceSchema, sourceTable, rowLimit, truncated, sizeBytes, rowCount, lastRefreshAt, lastStatus, lastError, schedule, canonicalId, catalogTableId}], limits: {defaultRowLimit, maxRowLimit, maxTotalMb, usedMb}}`. `copyConnectionId` is null before the first copy. `400` for a connection that is not a live database. |
| `POST /api/connections/{id}/copy/tables` | Body `{sourceTableId, tableName?, rowLimit?, schedule?: {frequency, time, day}}`; answers `202` with the run (its `connectionId` is the companion's). `sourceTableId` must be an active catalogued table or view of this connection (`404` otherwise; custom SQL tables `400`). `tableName` defaults to the source table's name (`[a-z][a-z0-9_]{0,62}`); `409` if that copy table holds another source table. Posting the same source table again reloads it with the new row limit and schedule. `409` while the connection is disabled. |

Refresh, schedule, delete and load history use the companion's usual endpoints: `POST /api/connections/{copyId}/
tables/{table}/refresh`, `GET`/`PUT .../schedule` (`MANUAL`, `HOURLY`, `DAILY`, `WEEKLY`), `DELETE
.../tables/{table}[?force=true]`, `GET /api/connections/{copyId}/runs`. A failed manual or scheduled refresh adds a
`DATA_REFRESH_FAILED` item to the table owner's feed and keeps the last good copy.

- **Never writes to the source.** The source is read in a read-only transaction of the connection's read-only pool
  (`set transaction read only` and the pool's own read-only session), `fetch-size` rows at a time (MySQL streams),
  with `statement-timeout-seconds` per read (the connection's own statement timeout applies too).
- **Row limit per table**: at most `rowLimit` rows are copied (`SELECT … LIMIT`/`TOP`, no ordering, so a partial copy
  is an arbitrary subset); `truncated: true` says the source had more. Above `max-row-limit` (or
  `easybi.connectors.imports.max-rows`) is `400`.
- **Size cap**: all copies together may use `max-total-mb` in the managed store (measured with
  `pg_total_relation_size`, plus the size of the rows being loaded); a load that would pass it fails and changes
  nothing.
- Each refresh reads the source table's **current catalog columns** (rescan the live connection after the source
  changes). Column names are made safe (`[a-z][a-z0-9_]`, `Order Id` → `order_id`); types map to `INTEGER`,
  `NUMBER`, `DATE`, `TIMESTAMP` (zoned values converted to UTC), `BOOLEAN` and `TEXT`.
- **Security (decision)**: a copy never widens access. The source table's enabled row and column policies apply to
  its copy as well, live (a change to the source's policies takes effect on the copy at once), matched by source
  column name, together with any policies attached to the copy itself; for a column with several column policies the
  stricter action wins (`HIDE` > `MASK_FULL` > `MASK_LAST4`). If a source row policy's column is missing from the
  copy, the copy shows no rows (fail closed) until it is copied again. `tables-without-row-policy=DENY` applies when
  neither the copy nor its source has a row policy.
- Not supported yet: incremental (append or change-based) refresh; every refresh replaces the whole table.

### SSRF protection

API requests may only use `http`/`https`, no credentials in the URL, and never reach loopback, link-local
(including `169.254.169.254`), private (10/8, 172.16/12, 192.168/16, 100.64/10, fc00::/7), multicast or reserved
addresses, unless the host is listed in `easybi.connectors.api.allowed-hosts` (`api.corp.example`,
`*.corp.example`) or `easybi.connectors.api.allow-private-networks=true`. Redirects are followed manually (at most
`max-redirects`), each target is checked again, and credentials are never sent to another host. Responses are
capped at `max-response-mb`. Limitation: the check resolves the host before the request, so a DNS name that
changes its answer between the check and the connection (DNS rebinding) is not caught; use `allowed-hosts`
style egress rules in the network for strict environments.

### Properties

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `easybi.secrets.key` | `EASYBI_SECRET_KEY` | none | Base64 32-byte key for connection secrets. |
| `easybi.datastore.url` | `EASYBI_DATASTORE_URL` | none | PostgreSQL JDBC URL of the managed data store; blank disables file and API connections. |
| `easybi.datastore.username` / `password` | `EASYBI_DATASTORE_USERNAME` / `_PASSWORD` | none | Owner account (creates schemas and tables). |
| `easybi.datastore.read-username` / `read-password` | `EASYBI_DATASTORE_READ_USERNAME` / `_PASSWORD` | none | Query account, without superuser rights; required for custom SQL on imported data. |
| `easybi.datastore.max-pool-size` | `EASYBI_DATASTORE_MAX_POOL` | `4` | Read pool size. |
| `easybi.datastore.statement-timeout-seconds` | `EASYBI_DATASTORE_STATEMENT_TIMEOUT` | `120` | Query timeout on imported data. |
| `spring.servlet.multipart.max-file-size`, `easybi.connectors.files.max-upload-mb` | `EASYBI_UPLOAD_MAX_MB` | `100` | Upload limit (413 above it). |
| `easybi.connectors.files.temp-dir` | `EASYBI_UPLOAD_TEMP_DIR` | `<java.io.tmpdir>/easybi-uploads` | Where uploads wait. |
| `easybi.connectors.files.upload-ttl-minutes` | `EASYBI_UPLOAD_TTL_MINUTES` | `60` | Unimported uploads are deleted after this. |
| `easybi.connectors.imports.max-rows` | `EASYBI_IMPORT_MAX_ROWS` | `5000000` | Rows per load; more fails the load. |
| `easybi.connectors.imports.max-columns` | `EASYBI_IMPORT_MAX_COLUMNS` | `1000` | Columns per table. |
| `easybi.connectors.imports.sample-rows` | `EASYBI_IMPORT_SAMPLE_ROWS` | `1000` | Rows read to infer types. |
| `easybi.connectors.imports.preview-rows` | `EASYBI_IMPORT_PREVIEW_ROWS` | `50` | Rows in a preview. |
| `easybi.connectors.api.allowed-hosts` | `EASYBI_API_ALLOWED_HOSTS` | none | Comma-separated hosts allowed even on private networks. |
| `easybi.connectors.api.allow-private-networks` | `EASYBI_API_ALLOW_PRIVATE_NETWORKS` | `false` | Turns the private-network check off. |
| `easybi.connectors.api.max-response-mb` | `EASYBI_API_MAX_RESPONSE_MB` | `20` | Per response. |
| `easybi.connectors.api.max-pages` | `EASYBI_API_MAX_PAGES` | `1000` | Server-wide page cap (the connection's `maxPages` applies too). |
| `easybi.connectors.api.max-redirects` | `EASYBI_API_MAX_REDIRECTS` | `5` | Redirects followed. |
| `easybi.connectors.refresh.poll-millis` | `EASYBI_REFRESH_POLL_MILLIS` | `60000` | How often due refreshes are looked for. |
| `easybi.connectors.copy.default-row-limit` | `EASYBI_COPY_DEFAULT_ROW_LIMIT` | `100000` | Rows copied per table when the request gives no `rowLimit`. |
| `easybi.connectors.copy.max-row-limit` | `EASYBI_COPY_MAX_ROW_LIMIT` | `1000000` | Largest `rowLimit` (also capped by `imports.max-rows`). |
| `easybi.connectors.copy.max-total-mb` | `EASYBI_COPY_MAX_TOTAL_MB` | `1024` | Space all database copies together may use in the managed store. |
| `easybi.connectors.copy.fetch-size` | `EASYBI_COPY_FETCH_SIZE` | `1000` | Rows read from the source per round trip (MySQL streams row by row). |
| `easybi.connectors.copy.statement-timeout-seconds` | `EASYBI_COPY_STATEMENT_TIMEOUT` | `600` | Timeout of one source read. |
| `easybi.connectors.athena.allow-default-credentials` | `EASYBI_ATHENA_ALLOW_DEFAULT_CREDENTIALS` | `false` | Lets Athena connections use the server's own AWS credentials chain. |

### Development setup

Create the managed data store database next to the platform database (LOCAL ONLY values, see
`application-dev.properties`):

```sh
psql "postgresql://easybi:easybi-local@localhost:55532/easybi" -c "create database easybi_data"
```

The dev profile sets `EASYBI_DATASTORE_URL=jdbc:postgresql://localhost:55532/easybi_data` and a LOCAL ONLY
`EASYBI_SECRET_KEY`. In any other environment generate a key with `openssl rand -base64 32` and keep it in your
secret store; losing it means re-entering every connection secret.

## Relationships, graph and lineage

PostgreSQL is the system of record. The relationship registry (`bi_relationship`), view dependencies
(`bi_view_dependency`) and sync history (`bi_graph_sync`) live in the platform database. Neo4j is a projection
that can always be rebuilt from them. When Neo4j is not configured or is down:

- Scans, datasets, the registry, join paths, lineage and impact keep working. Join paths and lineage use a
  breadth-first search over the platform database, which gives the same answer as Neo4j.
- Only the neighbourhood view and the rebuild endpoint answer `503` with the problem title `Graph unavailable`.

### Scope

Graph sync, name inference, view lineage and profiling only touch schemas that match
`easybi.graph.scope.schemas`. This is a comma-separated list of SQL `LIKE` patterns; blank means every schema. The
dev profile sets `bpa_final_1`. Scans still catalogue every schema the connection includes.

### What happens after each scan

Each step runs in order and is idempotent. A failing step is logged and never fails the scan.

1. **View lineage** reads the database's own dependency metadata:
   - PostgreSQL: `pg_depend`/`pg_rewrite`.
   - MySQL/MariaDB: `information_schema.VIEW_TABLE_USAGE`.
   - SQL Server: `sys.sql_expression_dependencies`.

   It stores VERIFIED view → base rows. A failure is recorded as a failed object (stage `VIEW_LINEAGE`).
2. **Discovery** registers relationships:
   - Each declared foreign key of an in-scope table is registered as `DATABASE_CONSTRAINT` / `VERIFIED`
     (confidence 1).
   - Name inference proposes `NAME_INFERENCE` candidates, always `PENDING_REVIEW` with confidence 0.30–0.95. The
     rules are `customer_id` → `customer(id)` (singular forms, and Camunda-style `act_xx_` prefixes:
     `proc_def_id_` → `act_re_procdef`) and same-name specific keys such as `employee_no`.
   - The target column is always a key of its table: the single-column primary key or a column that is unique on
     its own. A same-name match is not proposed when that name is a key of more than one table (ambiguous), when
     the source column is its own table's primary key too, or between tables that are copies of each other (at
     least 3 and 60% of their column names in common, such as `x` and `x_migration`). Same-name matches on names
     that do not look like identifiers (`process_key`, unlike `legacy_id` or `employee_no`) start at confidence
     0.35 instead of 0.65. Candidates under `inference.min-confidence` (0.5) are not proposed.
   - On a synthetic catalog shaped like a 125-table process database with 47 foreign keys
     (`NameInferenceNoiseTest`), this cut the candidates from 626 to 184, all of them `*_id`-style references.
   - A candidate never duplicates a declared key, and is never re-proposed once a reviewer has decided on it.
   - Inference is skipped above `inference.max-tables` in-scope tables, and is capped at `inference.max-candidates`.
   - Candidates and keys that disappeared from the source are removed. Rejected and human-defined rows are kept.
3. **Sync**: the connection's catalog partition and the content partition are synced to Neo4j, but only when
   something changed (or after a full scan). The content partition is also polled every `content-poll-millis` for
   new or changed datasets, reports and dashboards.

A relationship's `key` is stable (`rel.<table>.<column>.<target>.<hash>`, matching `[a-z][a-z0-9_.-]{0,79}`). Its
`signature` is the same in either direction, so the same join is registered only once.

### Graph model

Every node is `:Entity {uid, kind, partition, syncId}` plus one label. Writes use `MERGE` on `uid`. After each
partition sync, nodes and edges with an older `syncId` are deleted. A full rebuild also drops partitions that no
longer exist.

| Label | uid |
|---|---|
| `Database` | `db:<connection key>` |
| `Schema` | `schema:<canonical id>` |
| `Table`, `View` | `table:<canonical id>` |
| `Column` | `column:<canonical id>` |
| `Dataset`, `Report`, `Dashboard` | `dataset:<id>`, `report:<id>`, `dashboard:<id>` |

| Edge | Meaning |
|---|---|
| `CONTAINS_SCHEMA`, `CONTAINS_TABLE`, `HAS_COLUMN` | Catalog structure. |
| `REFERENCES` | Source → target table. Properties: `relationshipId`, `key`, `state`, `method`, `confidence`, `cardinality`, `sourceColumns`, `targetColumns`. Rejected relationships are not projected. |
| `DERIVED_FROM` | View → base table. |
| `USED_BY_DATASET` | Table or column → dataset. |
| `USED_BY_REPORT` | Dataset → report (latest and published versions). |
| `CONTAINS_VISUAL` | Dashboard → report. |
| `DEPENDS_ON` | Dashboard → dataset. |

The glossary adds `BusinessTerm` and `BusinessDomain` nodes (uids `term:<key>`, `domain:<key>`); see
"Ontology: what a term means".

Other features add partitions through the `GraphContributor` SPI (`com.easybi.graph.sync`), a bean that returns
nodes and edges for its own partition name.

### Endpoints

**Roles:**
- Readers are the catalog readers: `PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD`, `BI_DEVELOPER`, `ANALYST` and
  `AUDITOR`.
- Reviewers are `PLATFORM_ADMIN`, `DATA_ADMIN` and `DATA_STEWARD`.
- Every change is audited.

| Method and path | Who | Notes |
|---|---|---|
| `GET /api/relationships` | readers | Filters: `state` (or `ALL`, the same as leaving it out; other values `400`), `method`, `tableId` (either side), `schemaId`, `connectionId`, `minConfidence`, `includeRemoved`, `q` (case-insensitive text in either table's `schema.table` or the column names, at most 200 characters). Paging: `page`, `size` ≤ 100. Returns `{items, page, size, total}`. |
| `GET /api/relationships/{id}` | readers | |
| `POST /api/relationships/{id}/approve` | reviewers | Body `{note?}` (optional). Sets the state to `VERIFIED`. |
| `POST /api/relationships/{id}/reject` | reviewers | Sets the state to `REJECTED`, which survives rescans. |
| `PATCH /api/relationships/{id}` | reviewers | Body `{sourceColumns?, targetColumns?, cardinality?}`. Declared keys can only change `cardinality`. Answers `409` if the new columns match another relationship. |
| `POST /api/relationships` | reviewers | Body `{sourceTableId, sourceColumns, targetTableId, targetColumns, cardinality, note?}`. Creates a `HUMAN_DEFINED` / `VERIFIED` relationship and answers `201`. Answers `409` if it already exists. Answers `400` for mismatched column counts or types, or for tables in different connections. |
| `DELETE /api/relationships/{id}` | reviewers | `HUMAN_DEFINED` relationships only; any other answers `409`. Answers `204`. |
| `GET /api/graph/status` | readers | Returns `{enabled, available, error, scopeSchemas, lastSync, lastSuccessfulSync, counts: {nodes, edges}, recentFailures}`. |
| `GET /api/graph/syncs?limit=`, `GET /api/graph/syncs/{id}` | readers | Sync history. |
| `POST /api/graph/sync` | reviewers | Starts a full rebuild and answers `202 {id}`. Answers `503` when Neo4j is unavailable. |
| `GET /api/graph/join-path?from=&to=&includePending=false` | readers | Returns `{fromTableId, toTableId, found, path, ambiguous, alternatives, includesPending, source}`. The shortest path uses VERIFIED relationships (at most 8 hops). `ambiguous` is true when several paths are equally short; they are listed in `alternatives`. With `includePending`, PENDING_REVIEW and INFERRED edges are allowed and their hops have `verified: false`. Each hop is oriented along the path, with the cardinality seen from `fromTable`. `source` is `NEO4J` or `POSTGRES`. |
| `GET /api/graph/lineage?type=TABLE\|COLUMN\|DATASET\|REPORT\|DASHBOARD&id=&depth=5` | readers | Returns `{root, upstream, downstream, edges, truncated, source}`, with `depth` from 1 to 10 and at most 500 nodes. A column starts upstream at its table. |
| `GET /api/graph/impact?type=TABLE\|COLUMN&id=` | readers | Returns `{root, views, datasets, reports, dashboards, truncated, source}`. |
| `GET /api/graph/neighbourhood?uid=` or `?type=&id=`, `&hops=1&limit=100` | readers | Returns `{root, nodes, edges, truncated}`, with `hops` from 1 to 3 and `limit` from 1 to 300. Needs Neo4j (`503` otherwise). |

**Visibility:**
- Results only contain objects the caller may see. Catalog objects are visible to all readers.
- Datasets, reports and dashboards follow their own rules: workspace members see published content, contributors
  and admins also see drafts, and platform admins see everything.
- A root the caller cannot see, or one outside the scope, answers `404`.

### Dataset publish guard

A dataset join is **backed** when either of these holds:
- The registry has the same columns as `VERIFIED`.
- A declared foreign key covers them and no reviewer rejected it.

Unbacked joins are handled as follows:

- **Reporting:** they appear in the dataset detail and in `validate` as `unverifiedJoins`, plus a `warnings` entry.
  Each entry is `{alias, parentAlias, parentTableId, parentTable, parentColumns, tableId, table, columns,
  cardinality, relationship, relationshipId, relationshipState, kind, conditions}`. `kind` is `EQUALITY` for key
  joins, `RANGE` or `CROSS` otherwise; `conditions` describes range and CROSS joins in words.
- **Publishing:** `POST /api/datasets/{id}/publish` then answers `409` with the same list in the problem's
  `unverifiedJoins` property. Publishing with the body `{"acknowledgeUnverifiedJoins": true}` records each join
  instead:
  - A pending candidate is approved.
  - Otherwise a new `HUMAN_DEFINED` relationship is created, with the evidence `{datasetId, join}`.

  This is audited as `RELATIONSHIP_ACKNOWLEDGED`.
- **Rejected joins:** a join a reviewer rejected cannot be acknowledged (`409`).
- **Range and CROSS joins:** the registry and the graph hold key equality only, so these joins are always
  unverified. Acknowledging them records nothing in the registry, and each publish needs the acknowledgement again.
- **Who acknowledges:** only a data steward, data administrator or platform administrator (`403` otherwise).
- **Edits:** editing a published dataset cannot add a join that is not backed, including a new or changed range or
  CROSS join (`409` with `unverifiedJoins`). Unpublish it first, or have the join verified.

The body is optional, so existing clients that publish foreign-key joins are unaffected.

### Failed objects (META-15)

A scan records the objects it can list but not read: schemas without `USAGE` (stage `SCHEMA_ACCESS`), tables or
views without `SELECT` (`PRIVILEGES`), views without a readable definition (`VIEW_DEFINITION`) and tables without
columns (`COLUMNS`). There is one row per object and stage, with an `attempts` counter. A later scan that reads the
object marks the row `RESOLVED`.

- `GET /api/catalog/failed-objects?connectionId=&status=FAILED|RESOLVED|ALL` is for catalog readers. Each object
  carries `connectionKey` and `connectionId` (null if the connection is gone), so a retry needs no connection list.
- `POST /api/catalog/failed-objects/retry` with the body `{connectionId, ids?}` is for scan operators. It answers
  `202 {id, objects}` and starts a `RETRY` scan job that reads only those schemas and tables.

### Properties

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `easybi.graph.uri` | `EASYBI_GRAPH_URI` | none | Bolt URI; blank turns the Neo4j projection off. |
| `easybi.graph.username` / `password` | `EASYBI_GRAPH_USERNAME` / `_PASSWORD` | `neo4j` / none | Credentials. Never logged or returned. |
| `easybi.graph.database` | `EASYBI_GRAPH_DATABASE` | `neo4j` | Database name. |
| `easybi.graph.scope.schemas` | `EASYBI_GRAPH_SCOPE_SCHEMAS` | none (every schema) | `LIKE` patterns of the schemas the graph features may touch. |
| `easybi.graph.sync.batch-size` | `EASYBI_GRAPH_SYNC_BATCH_SIZE` | `500` | Rows per Neo4j write. |
| `easybi.graph.sync.connect-timeout-seconds` | `EASYBI_GRAPH_CONNECT_TIMEOUT_SECONDS` | `5` | Bolt connection timeout. |
| `easybi.graph.sync.query-timeout-seconds` | `EASYBI_GRAPH_QUERY_TIMEOUT_SECONDS` | `60` | Neo4j transaction timeout. |
| `easybi.graph.sync.health-cache-seconds` | `EASYBI_GRAPH_HEALTH_CACHE_SECONDS` | `15` | How long a reachability check is trusted. |
| `easybi.graph.inference.max-tables` | `EASYBI_GRAPH_INFERENCE_MAX_TABLES` | `2000` | Inference is skipped for larger scopes. |
| `easybi.graph.inference.max-candidates` | `EASYBI_GRAPH_INFERENCE_MAX_CANDIDATES` | `2000` | Candidates per connection and run. |
| `easybi.graph.inference.min-confidence` | `EASYBI_GRAPH_INFERENCE_MIN_CONFIDENCE` | `0.5` | Candidates with a lower confidence are not proposed (0–0.95). |
| `easybi.graph.content-poll-millis` | `EASYBI_GRAPH_CONTENT_POLL_MILLIS` | `60000` | Content change check. |

### Development setup

Start Neo4j with the other local services. It listens on 127.0.0.1 only: `57474` for the browser and `57687` for
Bolt.

```sh
docker compose up -d neo4j
```

The dev profile sets these LOCAL ONLY values:
- `EASYBI_GRAPH_URI=bolt://localhost:57687`
- `EASYBI_GRAPH_USERNAME=neo4j`
- `EASYBI_GRAPH_PASSWORD=easybi-local-neo4j`
- `EASYBI_GRAPH_SCOPE_SCHEMAS=bpa_final_1`

After the next scan, or after `POST /api/graph/sync`, the projection fills up. Without Neo4j running, the
application still starts, and `/api/graph/status` reports `available: false`.

AI ranking of candidates (KG-06) is not implemented yet. No AI model is called by these features.

## Profiling

Column profiling (PROF-01) is for `PLATFORM_ADMIN`, `DATA_ADMIN` and `DATA_STEWARD`. It only works on in-scope
schemas (`easybi.graph.scope.schemas`).

A job runs in the background through the connection's read-only pool and SQL dialect. Each table is profiled from
a bounded sample: the first `sample-rows` rows (`LIMIT`/`TOP`), at most `max-columns` columns, and every statement
under `statement-timeout-seconds`.

Per column, a profile records:
- The null count and percentage.
- The distinct count in the sample, and an estimate for the whole table.
- Min and max, for numbers and dates.
- The `top-values` most frequent values, for text columns with at most `low-cardinality-max` distinct values.

Values are cut to `max-value-length` characters. For columns under a HIDE or MASK column policy, min, max and top
values are never computed. This also applies when reading a stored profile after a policy was added. `notes`
explain gaps: `POLICY`, `HIGH_CARDINALITY`, `UNSUPPORTED_TYPE` or `NOT_ORDERABLE`.

| Method and path | Notes |
|---|---|
| `POST /api/profiles/jobs` | Body `{tableId}` or `{schemaId}` (exactly one), answers `202 {id}`. A schema job covers at most `max-tables-per-job` tables. Answers `400` when the schema is out of scope, `404` for an unknown table or schema, and `409` while a job of the same connection runs. |
| `GET /api/profiles/jobs?limit=20&tableId=`, `GET /api/profiles/jobs/{id}` | `tableId` keeps the jobs of that table and of its schema; custom SQL tables are not profiled (`POST` answers `400`). Each job is `{id, connectionKey, schemaId, tableId, status (RUNNING\|SUCCEEDED\|FAILED), triggeredBy, totalTables, processed, failed, startedAt, finishedAt, lastError}`. |
| `GET /api/profiles/tables/{tableId}` | Returns `{tableId, schema, table, sampleRows, sampled, rowEstimate, columnsTotal, columnsProfiled, profiledAt, millis, columns: [{column, dataType, nullCount, nullPct, distinctCount, distinctEstimate, min, max, topValues: [{value, count}], notes}]}`. Answers `404` if the table was never profiled. |

| Property | Environment variable | Default |
|---|---|---|
| `easybi.profile.sample-rows` | `EASYBI_PROFILE_SAMPLE_ROWS` | `10000` |
| `easybi.profile.statement-timeout-seconds` | `EASYBI_PROFILE_STATEMENT_TIMEOUT` | `30` |
| `easybi.profile.max-columns` | `EASYBI_PROFILE_MAX_COLUMNS` | `60` |
| `easybi.profile.top-values` | `EASYBI_PROFILE_TOP_VALUES` | `10` |
| `easybi.profile.low-cardinality-max` | `EASYBI_PROFILE_LOW_CARDINALITY_MAX` | `50` |
| `easybi.profile.max-value-length` | `EASYBI_PROFILE_MAX_VALUE_LENGTH` | `100` |
| `easybi.profile.max-tables-per-job` | `EASYBI_PROFILE_MAX_TABLES_PER_JOB` | `200` |

## Knowledge preparation

The Knowledge page (`/knowledge`) prepares a schema for questions: how ready it is, one inbox for everything the AI
or a check suggested, one meaning per repeated column name, joins typed as text, joins checked against the data, and
the join path Ask uses where tables join in several equally short ways. `/api/knowledge` is for PLATFORM_ADMIN,
DATA_ADMIN and DATA_STEWARD; the writes marked *admins* are for PLATFORM_ADMIN and DATA_ADMIN only.

| Endpoint | What it does |
|---|---|
| `GET /readiness?schemaId=` | Per schema in the graph scope: tables, profiled, empty, described (with AI drafts), reviewed, the same for columns, verified and pending joins, tables with rows that have a verified join, glossary links, `aiUse` and a 0–100 `score`. |
| `GET /inbox?schemaId=&type=DESCRIPTION\|JOIN&page=&size=` | What awaits review, most-used first (queries of the last 90 days). Joins carry a `detail` such as "Found by name inference · 98% of 340 values found on the other side". |
| `POST /inbox/decide` (*admins*) | `{items: [{type, id}], decision: APPROVE\|REJECT}`, at most 200; each item is decided on its own and failures are listed. |
| `GET /column-names?schemaId=&q=&minTables=2` | Column names repeated across tables, with their meanings so far. |
| `POST /column-names/apply` (*admins*) | `{schemaId, name, description, role?, unit?, values?, tableIds?, overwriteReviewed?}`: one approved meaning for every column of the name. Without a role each column keeps its role, unit and codes. |
| `PUT /schemas/{id}/ai-use` (*admins*) | `{aiUse: DRAFTS\|APPROVED_ONLY}`: whether Ask may read unreviewed AI text (marked as a draft) or only reviewed text. |
| `POST /joins` | `{schemaId, text, note?}` with `orders.customer_id = customer.id` (schema prefixes and `table.(a, b)` allowed): a verified, human-defined relationship. |
| `POST /join-checks` (*admins*), `GET /join-checks?schemaId=`, `GET /join-checks/{id}` | Checks a schema's joins against its data in the background (`202`; `409` while one runs). Suggested single-column joins get `evidence.valueOverlap` `{checked, matched, ratio}` and their confidence moves (≥98% found: 0.95, ≥90%: 0.85, <50%: at most 0.2). Id-like columns of tables with rows are then checked against single-column keys of other tables (pruned by type, profiled distinct counts and ranges); one or two matches of ≥95% become `VALUE_PROFILE` suggestions for review. Number columns need a name that holds the key's table name, or the AI role REFERENCE. Only counts leave the source. |
| `GET /join-ambiguities?schemaId=` | Where Ask had to ask which way two tables join (its clarifications), with the options, how often each was picked and the preferred one. |
| `GET /join-preferences?schemaId=`, `POST /join-preferences`, `DELETE /join-preferences/{id}` | `{relationshipIds, note?}`: one of the shortest verified paths between two tables, which Ask then uses instead of asking (a user's own choice still wins; a path that is no longer among the verified ones is ignored). |

| Property | Environment variable | Default |
|---|---|---|
| `easybi.knowledge.join-check-max-checks` | `EASYBI_KNOWLEDGE_JOIN_CHECK_MAX_CHECKS` | `300` |
| `easybi.knowledge.join-check-sample-values` | `EASYBI_KNOWLEDGE_JOIN_CHECK_SAMPLE_VALUES` | `1000` |
| `easybi.knowledge.join-check-timeout-seconds` | `EASYBI_KNOWLEDGE_JOIN_CHECK_TIMEOUT_SECONDS` | `20` |
| `easybi.knowledge.document-max-mb` | `EASYBI_KNOWLEDGE_DOCUMENT_MAX_MB` | `20` (also bounded by `EASYBI_UPLOAD_MAX_MB`) |
| `easybi.knowledge.document-chunk-chars` | `EASYBI_KNOWLEDGE_DOCUMENT_CHUNK_CHARS` | `6000` |
| `easybi.knowledge.document-max-chunks` | `EASYBI_KNOWLEDGE_DOCUMENT_MAX_CHUNKS` | `60` (parts the AI reads; the rest is kept, not read) |
| `easybi.knowledge.document-chunks-per-call` | `EASYBI_KNOWLEDGE_DOCUMENT_CHUNKS_PER_CALL` | `2` |
| `easybi.knowledge.example-max` | `EASYBI_KNOWLEDGE_EXAMPLE_MAX` | `3` (verified examples per question; `0` turns them off) |
| `easybi.knowledge.example-min-similarity` | `EASYBI_KNOWLEDGE_EXAMPLE_MIN_SIMILARITY` | `0.8` (cosine of the embedded questions) |
| `easybi.knowledge.example-min-word-overlap` | `EASYBI_KNOWLEDGE_EXAMPLE_MIN_WORD_OVERLAP` | `0.6` (share of keywords in common) |

### Documents

Specifications, change requests (CR), policies and glossaries that explain a schema's data. Stewards upload them;
an admin has the AI read them; stewards review the facts it proposes. Endpoints are under `/api/knowledge`.

- **Upload** (`POST /documents`, multipart `file`, `schemaId`, `title?`, `kind` = `CR|SPEC|POLICY|GLOSSARY|OTHER`):
  PDF (PDFBox, page by page), Word `.docx` (POI; tables as tab-separated rows) or UTF-8 `.txt`/`.md`. Only the
  text is kept, in parts of about `document-chunk-chars` that remember their page; the file itself is not stored.
  A scanned PDF without a text layer is refused (`400`). The same file twice in a schema is `409`.
- **Reading** (`POST /documents/{id}/read`, admins, `202`): feature `DOCUMENT_READ` on the **metadata** channel.
  Each call sends `document-chunks-per-call` parts, the schema's table names (with their reviewed description,
  at most 15,000 characters) and the approved glossary term names, all as untrusted data blocks. The document's
  text leaves for the configured model; nothing from the source database does. Every call is audited
  (`AI_REQUEST`, with `documentId`). Reading again replaces the pending facts and keeps decided ones. A restart
  marks a reading in progress as `FAILED`.
- **Facts** (`TERM`, `METRIC`, `TABLE`, `COLUMN`, `JOIN`, `CHANGE`) each cite a part, its page and a quote. A fact
  is **kept only when its quote is found in the part it cites** (or another part of the same call), comparing
  letters and digits only; the rest are counted in `factsDropped`. Table and column names are matched to the
  schema (case and schema prefix do not matter) and rewritten as the catalog spells them; a metric's formula is
  compiled against its table. What would stop a fact from being applied is its `problem`.
- **Review** (stewards): approving applies the fact as the reviewer, in one transaction:
  - `TERM`: a draft glossary term (it still goes through the glossary's review); `METRIC`: a draft term with its
    metric rule;
  - `TABLE`, `COLUMN`: the description (and code meanings) as reviewed;
  - `JOIN`: a verified manual relationship, or the approval of the same join the scan suggested;
  - `CHANGE`: nothing; approving records that it was seen.

  A reviewer can send an edited `payload` with the approval; it is cleaned and checked like the model's.
  `applied_ref` records what was created (`term:12`, `table:5`, `column:9`, `relationship:40`). Deleting a
  document removes its text and facts, never what approved facts created.
- **Impact** (`GET /documents/{id}/impact`): the tables its facts name (rejected facts aside), whether each is in
  the catalog, and the datasets, reports and dashboards downstream of the known ones (lineage, at most 30
  tables), plus the glossary terms mapped to or computed on them.

| Method and path | Notes |
|---|---|
| `POST /documents`, `GET /documents?schemaId=`, `GET /documents/{id}`, `DELETE /documents/{id}` | Upload (`201`), list, one, delete (`409` while it is being read). |
| `POST /documents/{id}/read` (*admins*) | `202`; `409` while reading, `503` when the metadata channel is off. |
| `GET /documents/{id}/facts?status=&kind=&page=&size=` | `{items, page, size, total}`; pending first. |
| `GET /documents/{id}/excerpts/{chunk}` | `{chunk, page, text}`: the part a fact cites. |
| `POST /facts/{factId}/decision` | `{decision: APPROVE\|REJECT, payload?, note?}`; `409` with the problem when it cannot be applied. |
| `POST /documents/{id}/facts/decide` | `{ids, decision}` (at most 200): `{done, failed: [{id, error}]}`. |
| `GET /documents/{id}/impact` | `{tables, datasets, reports, dashboards, terms, truncated}`. |

### Changes and preparing

After every metadata scan, each schema of that connection in the graph scope is compared with what the last scan
saw (`knowledge_table_state`: a table's column names and whether it was active). Nothing is sent to a model.

- **New**: a table this scan found first, or one that came back after being removed. A new business area is
  usually a new schema: all its tables are new.
- **Changed**: a table whose column names differ (added and removed columns are listed; type changes are not).
- **Removed**: a table that was active and the scan no longer finds. Glossary terms mapped to it, or with a rule on
  it, are listed as **affected terms**.
- A table seen for the first time by a scan that did not add it (the scan before this feature, or a schema newly
  in scope) only sets the baseline, so the first run after an upgrade reports nothing.

Each scan that changed something records one `knowledge_change` per schema (lists capped at 100, counts exact) and
sends PLATFORM_ADMIN, DATA_ADMIN and DATA_STEWARD users a `KNOWLEDGE_CHANGE` Feed item (`WARNING` when tables were
removed or terms are affected). Preparing is a separate, deliberate step because it costs model calls:
**Prepare** describes the tables without a description (`MISSING` mode, profiling first, on the metadata channel)
and checks the schema's joins against its data. It works the same for a few new tables and for a whole new schema.
A step that cannot start (the AI is off, a job or check is running, every table is described) is returned in
`notes`, and the other step still starts.

| Method and path | Notes |
|---|---|
| `GET /changes?schemaId=&status=OPEN\|HANDLED&limit=50` | Newest first, at most 200: counts, `details` `{newTables, changedTables, removedTables, affectedTerms}`, who prepared or handled it and the job ids. |
| `POST /changes/{id}/handled` | Stewards: the change was looked at (audited `KNOWLEDGE_CHANGE_HANDLED`). |
| `POST /schemas/{id}/prepare` (*admins*) | `{describe?, checkJoins?, tokenBudget?}` (both default true; both false is `400`): `{descriptionJobId, joinCheckId, tablesToDescribe, notes}`. Open changes of the schema record the job ids. Audited `KNOWLEDGE_SCHEMA_PREPARED`. |

### Learning from use

Users rate the answers in their own conversations; stewards turn right answers, or corrected wrong ones, into
**verified examples** that Ask shows its model for similar questions (Flyway V34).

- **Rating** (`PUT /api/conversations/{id}/messages/{messageId}/feedback`, the conversation's owner):
  `{rating: UP|DOWN, reason?, comment?}`; `reason` (DOWN only) is `WRONG_DATA`, `WRONG_JOIN`, `WRONG_FILTER`,
  `WRONG_CALCULATION`, `WRONG_CHART`, `UNCLEAR` or `OTHER`. Only an ASSISTANT answer with a query can be rated
  (`400` otherwise); one rating per answer, changed by rating again, withdrawn with `DELETE` (not once it is an
  example). The question and answer are copied, so the rating outlives the conversation. Conversation messages
  carry the owner's `feedback`.
- **Review** (stewards, under `/api/knowledge`): `GET /feedback?status=NEW|REVIEWED&rating=UP|DOWN&workspaceId=`
  (new and wrong ones first), `GET /feedback/{id}`, `POST /feedback/{id}/review` `{note?}`, and
  `POST /feedback/{id}/example` `{question?, query?, note?}` (`201`). A wrong answer needs its corrected `query`
  (on the same dataset or proposed dataset); `409` when it is already an example.
- **Examples** (stewards): `GET /examples?workspaceId=&status=ACTIVE|RETIRED&q=&page=&size=`, `GET /examples/{id}`,
  `POST /examples` `{workspaceId, question, datasetId | proposedDataset, query, title?, note?}`,
  `PATCH /examples/{id}` `{question?, query?, note?, status?}`, `DELETE /examples/{id}`. Every answer is checked
  when saved, **as the steward and with their security**: the dataset must be readable in the workspace and the
  query must compile on it, or the proposed dataset must resolve and the query compile against it. What it reads
  is recorded: its tables, the columns the query uses (through formulas and the dataset's calculated fields too;
  for a proposed dataset every field and join column, since the model sees it whole), and whether it holds literal
  values (filter values, text in formulas). The question is embedded on the metadata channel when embeddings are
  set up.
- **In Ask**: for each interactive question the active examples are scored: the cosine of the two question
  vectors when both were embedded with the same model (the question is embedded at most once per question), else
  the share of keywords in common. Those over `example-min-similarity` or `example-min-word-overlap` are offered,
  best first, at most `example-max`, and **only to a caller who may read all of it**: an example on a dataset needs
  that dataset to be readable in the workspace asked in; every table must be readable with rows; no column it uses
  may be hidden or masked for the caller; and one with literal values is skipped when the caller has a row policy
  on its tables. The model gets them in an `examples` data block (question, dataset or proposed tables and joins,
  query) with the instruction to answer a close variant the same way. `used_count` and `last_used_at` count how
  often each was shown. An example whose dataset was deleted is `stale` and never shown.

## Set up data (guided flow)

`/api/setup` feeds the "Set up data" page (`/setup`): for each connection and schema, how far it is from connected
to ready for questions. It only reads what already exists (connections, scans, the catalog, AI descriptions, the
relationship registry, Ask's join clarifications and preferred paths, the glossary, the AI channel settings and
running jobs); the actions it leads to keep their own endpoints and role checks. For PLATFORM_ADMIN, DATA_ADMIN and
DATA_STEWARD (others `403`). Counts are grouped per schema in SQL, so a connection with thousands of tables costs a
handful of queries; the counts follow the knowledge readiness ("described" includes AI drafts, "reviewed" only
database comments and approved AI text).

| Method and path | Returns |
|---|---|
| `GET /api/setup/connections` | `{connections: [{connection, lastScan, schemas, schemasReady}], ai: {describe, ask}, permissions: {canManage, canConfigureAi}}`. Each schema is `{id, name, tables, described, reviewed, inScope, requiredDone, requiredTotal, ready, next}`. |
| `GET /api/setup/status?connection={id}&schema={id}` | The flow for one connection; without `schema`, the first schema in the graph scope that has tables. `404` for an unknown connection or a schema of another connection. |

`status` returns `{connection, schemas, schema, lastScan, describeJob, otherDescribeJobRunning, joinCheck, detail,
ai, permissions, steps, next, requiredDone, requiredTotal, ready}`:
- `connection`: `{id, key, name, type, typeDisplayName, category, imported, status, lastTestedAt, lastTestOk,
  lastError, tables}`; `lastError` only for administrators.
- `describeJob`: the schema's latest AI description job `{id, status, totalTables, processed, described, failed,
  startedAt, finishedAt, lastError}`; `joinCheck`: its latest join check. Poll while a step is `IN_PROGRESS`.
- `detail`: `{aiUse, score, tables, columns, foreignKeys, profiled, described, reviewed, tableDrafts, missing,
  columnsDescribed, columnsReviewed, columnDrafts, joinsVerified, joinsPending, tablesWithRows, linkedTables,
  ambiguitiesOpen, ambiguitiesResolved, preferredPaths, termsApproved, termsInReview, metrics}`. Ambiguities are
  the table pairs where Ask had to ask which way to join (its latest 500 clarifications); open ones have no
  preferred path. Terms are those mapped to a table or column of the schema, or with a rule on one of its tables.
- `permissions.canManage` (PLATFORM_ADMIN, DATA_ADMIN): may test, scan and prepare. `canConfigureAi`
  (PLATFORM_ADMIN): may open Admin → AI settings.
- `steps`: `[{id, state, message, optional}]` in order, `state` one of `DONE`, `IN_PROGRESS`, `ATTENTION`,
  `NOT_STARTED`, `UNAVAILABLE`:

| Step | Done when | Otherwise |
|---|---|---|
| `CONNECT` | The last test passed, the connection is an import, or a scan has read it. | `ATTENTION` when disabled, in error or the last test failed; `NOT_STARTED` when never tested. |
| `SCAN` | The catalog holds the schema's tables. | `IN_PROGRESS` while a scan runs; `ATTENTION` when the last scan failed or the schema has no tables; `NOT_STARTED` before the first scan or import. |
| `DESCRIBE` | Every table has a description. | `IN_PROGRESS` while its description job runs; `UNAVAILABLE` when the metadata AI channel is off; `NOT_STARTED` when none has; `ATTENTION` when some lack one. |
| `REVIEW` | No table or column description is an unreviewed draft. | `NOT_STARTED` with nothing described; `ATTENTION` while drafts wait. |
| `RELATIONSHIPS` | No suggested join waits, no ambiguity is open, and some join is verified (or the schema has one table). | `UNAVAILABLE` outside the graph scope (then it does not count); `IN_PROGRESS` during a join check; `ATTENTION` with pending joins or open ambiguities; `NOT_STARTED` without verified joins. |
| `TERMS` (optional) | An approved term or metric is on the schema. | `ATTENTION` while one waits for review; `NOT_STARTED` otherwise. |
| `READY` | Every required step that applies is done. | `NOT_STARTED`. |

`next` is the step to work on: the first required step not done, else `TERMS` when it needs attention, else
`READY`. `requiredDone` of `requiredTotal` counts the required steps (Connect to Relationships).

## Metadata import and export

Business metadata moves in and out as files: the glossary (XLSX or CSV), catalog annotations (XLSX), relationships
(CSV), knowledge packs (JSON: everything prepared for Ask on one connection) and environment bundles (JSON) for moving a configuration from one environment to another (dev → prod). Only
metadata: never data rows, never secrets. Everything refers to everything else by a **stable key** or name, never by
numeric id:

- Workspaces, datasets, reports, dashboards, glossary domains and terms have a `key` matching
  `[a-z][a-z0-9_.-]{0,79}`. Flyway V21 added it where it was missing, filled from the name: a workspace's key is its
  name in snake case (`Sales Team` → `sales_team`), content keys are `<workspace key>.<name>` (`sales_team.orders`),
  with `_2`, `_3` … when taken. New objects get one the same way. Renaming does not change a key.
- Catalog objects by connection key, schema, table (and column). Users by username. Access attributes by name.
- Relationships by their own `key`, and are matched by their direction-independent signature.

There are no catalog tags in EasyBI yet, so no file carries tags.

The stable `key` is part of the workspace (list and detail), dataset, report and dashboard responses, so clients
can build `workspaces=` filters for bundle exports. `GET /api/catalog/schemas` gives each schema's `connectionId`
and `connectionKey`, so readers can choose a connection for an export without the administrators' connection list.
`GET /api/metadata/imports/limits` (`PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD`) answers `{maxImportMb,
maxImportRows, maxExportRows}`.

### Imports: dry run, apply, history

Every import is `multipart/form-data` with the file in part `file`, and answers `200` with an import job:

- `mode=DRY_RUN` (the default) works out the full plan and changes nothing. It really runs every row inside a
  transaction that is rolled back, so the plan is exactly what applying would do.
- `mode=APPLY` carries the plan out in **one transaction**. It commits only when no row has a conflict or error;
  otherwise nothing changes and the job is `FAILED`. With `skipErrors=true` the other rows are applied.
- Imports are **idempotent and additive**: an unchanged row writes nothing (and gets no new version or audit
  event); a blank cell means "no change"; synonyms, mappings, policies, members and objects that a file does not
  mention are kept. Nothing is ever deleted or unpublished.
- Each row runs in its own savepoint. A row that answers `409` (or clashes with a unique constraint) is a
  `CONFLICT`; a row that answers any other `4xx` (unknown object, bad value) is an `ERROR`. Rows are planned in the
  order they are carried out (for a glossary: domains, parents first, then terms, then mappings).
- A file that cannot be read at all answers `400` (a problem with `detail`), more than
  `easybi.metadata.max-import-mb` answers `413`, more rows than `max-import-rows` answers `400`. These attempts are
  stored as `FAILED` jobs too (except an empty upload or a file over the size limit, which are refused first).
- Every attempt is audited as `METADATA_IMPORT` (job id, artifact, format, mode, status, applied, file name, counts).
  The audit events of the rows themselves (`GLOSSARY_TERM_CREATED`, `DATASET_CHANGED`, …) are written only when the
  changes are committed.

The job (`ImportJob`):

```json
{"id": 12, "artifact": "GLOSSARY|CATALOG|RELATIONSHIPS|BUNDLE", "format": "XLSX|CSV|JSON",
 "mode": "DRY_RUN|APPLY", "status": "SUCCEEDED|FAILED", "applied": false,
 "fileName": "glossary.xlsx", "fileSize": 10422, "fileSha256": "…",
 "options": {"asApproved": false, "skipErrors": false},
 "counts": {"total": 7, "create": 3, "update": 1, "unchanged": 2, "conflict": 0, "error": 1},
 "error": null, "username": "bi.admin", "startedAt": "…", "finishedAt": "…",
 "plan": [{"sheet": "Terms", "row": 2, "objectType": "TERM", "ref": "net_revenue",
           "action": "CREATE|UPDATE|UNCHANGED|CONFLICT|ERROR", "reason": "…", "changes": ["definition"]}]}
```

`row` is the 1-based data row under the header (for bundles, the position in its list); `changes` lists what an
`UPDATE` changes; `reason` explains a conflict or error, or adds a note (`Approved on import`, `Left as a draft: …`).
`error` says why a whole import did not apply. A `FAILED` apply has `applied: false`.

| Method and path | Roles | Notes |
|---|---|---|
| `GET /api/metadata/glossary/export?format=xlsx\|csv` | catalog readers | Default `xlsx`. |
| `POST /api/metadata/glossary/import` | `PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD` | `mode`, `asApproved=false`, `skipErrors=false`, `format=xlsx\|csv` (default from the file name). |
| `GET /api/metadata/catalog/export?connection=<key>&schema=<name>` | catalog readers | XLSX. `connection` is required (`404` unknown), `schema` optional. |
| `POST /api/metadata/catalog/import` | `PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD` | XLSX. `mode`, `skipErrors`. |
| `GET /api/metadata/relationships/export?connection=&schema=&state=` | catalog readers | CSV. `state`: `VERIFIED` (default), `PENDING_REVIEW`, `INFERRED`, `REJECTED` or `ALL`. |
| `POST /api/metadata/relationships/import` | `PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD` (reviewers) | CSV. `mode`, `skipErrors`. |
| `GET /api/metadata/knowledge/export?connection=<key>&schema=<name>` | `PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD` | JSON knowledge pack. `connection` required (`404` unknown), `schema` optional. See below. |
| `POST /api/metadata/knowledge/import` | `PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD` | JSON. `mode`, `skipErrors`, `connection=<key>` (apply to another connection than the pack's). |
| `GET /api/metadata/bundle/export?sections=&workspaces=&includeMembers=false` | catalog readers | JSON. See below. |
| `POST /api/metadata/bundle/import` | `PLATFORM_ADMIN` | JSON. `mode`, `includeMembers=false`, `asApproved=false`, `skipErrors=false`. |
| `GET /api/metadata/imports?artifact=&page=0&size=20` | `PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD` | Newest first, `{items, page, size, total}` without plans. Platform administrators see every job; others their own. |
| `GET /api/metadata/imports/{id}` | same | The job with its plan; `404` for someone else's job (unless platform administrator). |

Catalog readers are `PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD`, `BI_DEVELOPER`, `ANALYST` and `AUDITOR`
(`VIEWER` gets `403`). Exports are file downloads (`Content-Disposition: attachment`) and are audited as
`METADATA_EXPORT` (artifact, format, file name, counts, scope). An export with more rows than
`easybi.metadata.max-export-rows` answers `400` and asks to narrow it down.

**Spreadsheet safety.** A cell that starts with `=`, `+`, `-`, `@`, tab or carriage return is written with a leading
`'` so that spreadsheet programs do not run it as a formula; an import removes that `'` again.

### Glossary files

XLSX: sheets `Domains`, `Terms` and `Mappings` (any may be missing). CSV: one file with every column and a `record`
column (`DOMAIN`, `TERM` or `MAPPING`) saying which columns a row uses. Header names are case-insensitive; lists in a
cell are separated by `|`.

| Sheet | Columns (required in bold) |
|---|---|
| Domains | **key**, **name**, description, parent_key, owner (username) |
| Terms | **key**, **name**, **definition**, domain_key, owner, certified (`true/false/yes/no/1/0`), synonyms (`a\|b`), status (export only) |
| Mappings | **term_key**, **target_type** (`TABLE`, `COLUMN`, `DATASET`, `DATASET_FIELD`), connection, schema, table, column, dataset (key), field |

CSV columns: `record, key, name, description, definition, parent_key, domain_key, owner, certified, synonyms, status,
term_key, target_type, connection, schema, table, column, dataset, field`.

- New terms are created as `DRAFT` (comment `Imported`). With `asApproved=true` an importer who may approve (a
  steward) gets them submitted and approved in the same import, still versioned and audited; when
  `easybi.glossary.require-different-approver` is on they are only submitted.
- A changed `APPROVED` term becomes a pending revision, as in the app (`asApproved` approves it). A `DEPRECATED` term
  with changes is a `CONFLICT`. Missing synonyms are added; none are removed.
- Export: domains parents first, terms with their live text (not a pending revision), mappings to datasets the
  caller cannot read are left out.

### Catalog annotation files

XLSX with sheets `Tables` (`connection, schema, table, object_type, description, source_comment, terms`) and
`Columns` (`connection, schema, table, column, data_type, description, source_comment, terms`). The export holds the
active tables and columns of one connection (optionally one schema): the business description (an approved
description, empty otherwise), the source's own comment (read-only), and the glossary term keys mapped to the object.

On import only `description` and `terms` are read. A description (at most 1000 characters for tables, 500 for
columns; whitespace collapsed) is stored as the approved business description, exactly as approving one in the app
(audited). Listed terms are mapped when not mapped yet. Unknown connections, tables or columns are an `ERROR` row:
an import never creates catalog objects.

### Relationship files

CSV with columns `key, connection, source_schema, source_table, source_columns, target_schema, target_table,
target_columns, cardinality, state, method, note` (`source_columns`/`target_columns` are `|`-separated, in the same
order). On import `key`, `state` and `method` are ignored:

- An unknown join is created as `HUMAN_DEFINED` and `VERIFIED` by the importer (cardinality default `MANY_TO_ONE`).
- A known `PENDING_REVIEW` or `INFERRED` one is approved (note as the review note); a different `cardinality` is
  changed (a row written in the other direction is understood).
- A `REJECTED` one is a `CONFLICT`: approve it in the app if it is right after all.

Only reviewers (`PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD`) may import (`403` for others).

### Knowledge packs

A knowledge pack (`easybi-knowledge-<connection>[-<schema>].json`) carries what stewards prepared so Ask can answer
questions on one connection, to move it to another environment, keep it in version control, or restore it. Only
**reviewed** knowledge goes in; drafts stay behind. Written without empty values:

```json
{"format": "easybi-knowledge-pack", "version": 1, "exportedAt": "…", "exportedBy": "steward",
 "connection": "sales_db",
 "schemas": [{"schema": "sales", "aiUse": "APPROVED_ONLY"}],
 "tables": [{"schema", "table", "description", "kind", "grain",
             "columns": [{"column", "description", "role", "unit", "values": [{"value", "meaning"}]}]}],
 "relationships": [{"from": {"schema", "table", "columns": []}, "to": {…}, "cardinality", "state", "note"}],
 "joinPreferences": [{"path": [{"from": {…}, "to": {…}}], "note"}],
 "ontology": [{"term", "kind", "table": {"schema", "table"}, "expression", "filter", "unit",
               "relations": [{"relation", "term"}]}],
 "examples": [{"workspace", "question", "dataset", "proposedDataset", "query", "title", "note", "status"}]}
```

- **tables / columns:** the `APPROVED` table and column knowledge (a table with only reviewed columns is listed
  without its own description).
- **relationships:** `VERIFIED` and `REJECTED` joins between tables of the scope (suggestions are left out).
- **joinPreferences:** preferred join paths whose every join is still verified.
- **ontology:** glossary terms whose rule or mapping is on a table of the scope: the rule and the term's outgoing
  relations, by term key. The terms themselves travel in the glossary file or a bundle.
- **examples:** verified Ask examples whose tables are all in the scope, by workspace and dataset key (or with the
  proposed dataset spelled out by schema and table name).

Exporting needs a steward role, because examples carry questions and their queries.

Importing compares each row with what is there and writes only what differs (sheets `schemas`, `tables`,
`columns`, `relationships`, `joinPreferences`, `ontology`, `relations`, `examples`). Whatever it writes is reviewed
by the importer (`APPROVED`, with them as reviewer):

- The catalog is never created: a table or column the target does not have is an `ERROR` row. Scan first.
- A join is approved or rejected when the target has it, created as a verified hand-defined join when it does not,
  and a rejected join the target never suggested is `UNCHANGED` ("nothing to reject").
- A preferred path needs every join verified on the target (import the relationships in the same pack, or first).
- A glossary term missing on the target is an `ERROR` ("import the glossary first").
- Examples are checked as the importer, with their security, exactly like examples saved by hand: the importer must
  be able to read the dataset and the query must compile. An example with the same question (case aside) in the same
  workspace is updated (query, note, status) instead of duplicated. A dry run does not embed example questions (no
  model call); an apply does, when embeddings are set up.
- `connection=<key>` applies a pack to another connection (a copy of the same database under another name):
  tables and columns are matched by schema and name.

Imports and exports are audited like the other metadata files (`METADATA_EXPORT`, the import job), and the services
underneath audit each change they make (relationship reviews, ontology rules, examples).

### Environment bundles

A JSON document (`easybi-bundle.json`), written without empty values:

```json
{"format": "easybi-bundle", "version": 1, "exportedAt": "…", "exportedBy": "bi.admin",
 "sections": ["GLOSSARY", "VIRTUAL_TABLES", "WORKSPACES", "DATASETS", "REPORTS", "DASHBOARDS", "ACCESS"],
 "connections": [{"key": "sales_db", "name": "Sales", "type": "POSTGRES"}],
 "glossary": {"domains": [{"key", "name", "description", "parentKey", "owner"}],
              "terms": [{"key", "name", "definition", "domainKey", "owner", "certified", "synonyms": [], "status"}],
              "mappings": [{"termKey", "targetType", "connection", "schema", "table", "column", "dataset", "field"}]},
 "virtualTables": [{"connection", "name", "description", "sql"}],
 "workspaces": [{"key", "name", "description", "color", "icon", "members": [{"username", "role"}]}],
 "datasets": [{"key", "workspace", "name", "description", "status",
               "tables": [{"alias", "connection", "schema", "table", "parentAlias", "joinType", "cardinality",
                           "joinColumns": [{"parentColumn", "childColumn"}],
                           "rangeConditions": [{"parentColumn", "operator", "childColumn", "childEndColumn",
                                                "endInclusive"}]}],
               "fields": [{"name", "tableAlias", "column", "label", "description", "role", "aggregation", "format"}],
               "calculatedFields": [{"name", "label", "description", "expression", "role", "aggregation",
                                     "format"}],
               "hierarchies": [{"name", "levels": ["<field>"]}]}],
 "reports": [{"key", "workspace", "name", "description", "dataset": "<dataset key>", "visual": {…},
              "query": {… without datasetId}, "published": true}],
 "dashboards": [{"key", "workspace", "name", "description",
                 "pages": [{"id", "name",
                            "tiles": [{"id", "type", "report": "<report key>", "x", "y", "w", "h", "titleOverride",
                                       "markdown"}]}],
                 "filters": [{"id", "label", "field", "operator", "values", "appliesTo": ["<dataset key>"]}],
                 "published": true}],
 "access": {"attributes": [{"name", "description", "sourceType", "claimPath", "valuePrefix"}],
            "rowPolicies": [{"connection", "schema", "table", "column", "attribute", "exemptRoles", "enabled",
                             "description"}],
            "columnPolicies": [{"connection", "schema", "table", "column", "action", "exemptRoles", "enabled",
                                "description"}]}}
```

**Export** (`sections` is a comma-separated list, default all the caller may export; `workspaces` a list of
workspace keys, default all visible):
- Only what the caller can see: their workspaces (every workspace for platform administrators), the datasets,
  reports and dashboards they can read there (editors get the latest version, viewers the published one;
  `published` says whether that version is the published one), and the glossary.
- `ACCESS` only for `PLATFORM_ADMIN` and `DATA_ADMIN` (asking for it otherwise is `403`). Users' attribute values
  are never exported.
- `VIRTUAL_TABLES` (every custom SQL table, with its SQL as written) only for `PLATFORM_ADMIN`, `DATA_ADMIN` and
  `BI_DEVELOPER`; left out of the default for others, `403` when they ask for it.
- `members` only with `includeMembers=true`, and only for workspaces the caller administers.
- **Never** connection settings, passwords, API keys, tokens or numeric ids. `connections` lists the keys the bundle
  uses, with name and type for information.

**Import** (`PLATFORM_ADMIN` only), in this order: connections (checked only), glossary domains and terms,
custom SQL tables, attributes, row policies, column policies, workspaces (and members with `includeMembers=true`), datasets, reports,
dashboards, glossary mappings.
- A connection that does not exist in the target with the same key (or has another type) is an `ERROR` row
  (`Create it under Data → Get data with the key '…' first`); objects using it fail too. Bundles never create
  connections.
- Objects are matched by key. A new one is created and given the bundle's key; an existing one gets a new revision
  (dataset) or version (report, dashboard) only when it differs, and must be in the same workspace (else
  `CONFLICT`). A different object with the same name is a `CONFLICT`.
- A dataset's `calculatedFields` are formulas in EasyBI's expression language (`[field]` references), never SQL,
  and are checked like those saved in the app. Left out of a dataset, they keep the target's current ones; an empty
  list removes them. A changed formula makes the dataset an `UPDATE` (`changes` lists `calculatedFields`).
- `published` objects are published after import. A dataset whose joins no verified relationship backs is left as a
  draft with a note (`Left as a draft: …`), since publishing it would need an acknowledgement in the app.
- A custom SQL table is matched by connection key and name. Its SQL is checked and run (`LIMIT 0`) on the target
  connection exactly as when an author saves it (`ERROR` row if it fails there); a changed SQL or description is an
  `UPDATE`. Datasets and policies refer to it as schema `easybi_virtual`, table `<name>`.
- Glossary terms follow the glossary rules (`asApproved`). Policies are matched by table, column (and attribute)
  and brought in line with the bundle.

### Properties

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `easybi.metadata.max-import-mb` | `EASYBI_METADATA_MAX_IMPORT_MB` | `20` | Largest import file (at most 100). Larger answers `413`. |
| `easybi.metadata.max-import-rows` | `EASYBI_METADATA_MAX_IMPORT_ROWS` | `10000` | Data rows (all sheets) or bundle objects one import accepts. |
| `easybi.metadata.max-export-rows` | `EASYBI_METADATA_MAX_EXPORT_ROWS` | `100000` | Rows one export may write. |
