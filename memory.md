# EasyBI – project memory (read this first)

Shared notes so any Claude session (laptop or server) can continue the work. Keep it current: update it at the
end of a work session, in the same commit as the code. Never write passwords, keys or tokens here.

## What it is
EasyBI is an AI-first BI platform, "Power BI-style, but with AI", built for databases with thousands of tables.
The original spec is `enterprise_bi_platform_brd_prd.md`. The owner changed its scope; the decisions below win
over the BRD.

## Decisions made by the owner
- **Priorities:** AI and the visual report and dashboard builder come first. Catalog and governance are plumbing.
- **Wave 6 (2026-12-11):** the owner asked for Neo4j, the business glossary, metadata extraction and import/export.
  - Neo4j is a projection. PostgreSQL stays the system of record, and everything except the graph explorer keeps
    working without Neo4j.
  - Import/export moves **metadata only**: glossary, catalog descriptions and term mappings, relationships, and
    whole-environment bundles. It never exports report data. Email delivery comes later.
  - In dev, the graph, join inference, profiling and embeddings only cover schema `bpa_final_1` (125 tables, 47
    foreign keys), never the 4,264-table catalog.
- **Wave 7 (2026-12-11):** "do all needed to make it accurate and serve complex scenarios".
  - **The AI never writes SQL.** It fills in a structured query definition; our compiler writes the SQL with
    security applied.
  - Joins come from verified relationship paths, never from the AI. When two paths are equally likely, Ask asks
    which one.
  - Ask uses keyword plus embedding retrieval. A 68-question accuracy gold set exists for `bpa_final_1`.
  - Custom SQL tables may be written only by PLATFORM_ADMIN and DATA_ADMIN, because they bypass the policies of
    the tables they read.
- **Knowledge preparation is the USP (owner, 2026-12-12):** "a full ecosystem so that our data is prepared and we
  can generate any SQL from questions": AI-drafted table and column descriptions grounded in the data, metadata
  generated where missing, an ontology on the glossary, human review (edit descriptions, type joins), documents
  (CRs, specs) as a source, adapting when new tables or businesses arrive, and import/export of all of it.
  - Everything the AI drafts is a draft until a person approves it; per schema, Ask can be limited to reviewed
    knowledge only (`aiUse` APPROVED_ONLY).
  - Documents yield facts only when the quoted text is found in the document; approving applies them as the steward.
  - Verified examples are checked as the steward who saves them and shown to Ask only for callers who may read
    everything they touch. Knowledge packs never carry data rows, only reviewed knowledge.
- **Source data:** PostgreSQL first. Connectors also cover MySQL/MariaDB and SQL Server (queried live), plus CSV,
  Excel and REST API (imported into a managed Postgres store, `easybi_data`).
- **Identity:** Keycloak via OIDC (the backend-for-frontend pattern, using a session cookie). A LOCAL password
  mode exists for tests.
- **Row and column security** is configurable. Admins define attributes and row/column policies, with column
  HIDE or MASK. Nothing is hard-coded.
  - **Open question for the owner:** tables without a row policy default to ALLOW (configurable to DENY).
- **AI:** OpenAI, Google Gemini (the native **Interactions API**, `POST /{v1|v1beta}/interactions`) or any
  self-hosted OpenAI-compatible server. Chosen by configuration. Off by default.
  - **Two AI channels (owner, 2026-12-12), not one central provider:** the interactive app (Ask, Explain, Home,
    conversations, eval) runs on a hosted API model; ingestion and metadata building (table descriptions,
    glossary drafts, embeddings) may run on a local model. Each channel has its own provider, URL, key, model and
    rate limit.
    - Built on branch `server/ask-clarification`. `easybi.ai.*` (EASYBI_AI_*) stays the interactive channel;
      `easybi.ai.metadata.*` (EASYBI_AI_METADATA_*) is the metadata channel. Routing is by `AiGateway.Feature`:
      ASK and EXPLAIN go to interactive; TABLE_DESCRIPTION, GLOSSARY_DRAFT and EMBEDDING go to metadata.
    - EASYBI_AI_METADATA_ENABLED blank means the metadata features use the interactive settings (only
      EASYBI_AI_METADATA_EMBEDDING_MODEL applies); `true` gives the channel its own settings; `false` turns it off.
    - The embedding model is `easybi.ai.metadata.embedding-model`, else `easybi.ai.embedding-model`. Ask's question
      is embedded on the metadata channel. Vectors of another model or dimension are ignored (status
      REINDEX_REQUIRED) until a rebuild. The guard keys on the model name only.
    - A model on the server host is `http://host.docker.internal:<port>/v1`, and it must listen on the docker
      bridge (Ollama: `OLLAMA_HOST=0.0.0.0`, firewalled). See backend/README.md, "Two AI channels".
  - **AI settings in the UI (owner, 2026-12-12: "take these variables on the settings UI").** Merged into
    `main` on 2026-12-12 (from `server/ai-settings-ui`). A PLATFORM_ADMIN sets both channels under
    Admin → AI settings; the env vars stay the defaults.
    - A value saved in the app overrides the env; a blank field falls back to the env, then the provider default.
      "Reset to environment" per channel. Metadata `enabled` is ON/OFF/SHARED (SHARED = blank env = same as
      interactive).
    - Stored in `ai_channel_setting` (Flyway V27). The key is encrypted with EASYBI_SECRET_KEY and never
      returned (`apiKeySet`, source, last 4 for long keys); blank keeps it, `keyAction` CLEAR/ENVIRONMENT.
    - Applied at runtime by swapping `AiChannelRegistry` atomically (no restart). Assumes one backend instance.
    - A key not typed in the same save only goes to the provider and host it already went to (or, for the
      environment's key, the environment's own); changing the base URL or provider needs the key typed again.
      This stops an admin from sending a key they cannot read to a server of their choosing.
    - PLATFORM_ADMIN only, because the base URL can reach internal hosts. Every save, reset and test is audited
      with the key masked. "Test connection" sends one tiny completion or embedding, only on click.
- **Look and feel:**
  - Features inspired by AWS Quick: chat-first Home, Spaces, Library, Feed, Routines.
  - A Power BI-style left rail with large icons.
  - Violet theme, with a logo that is a gradient rounded square, rising bars and an AI sparkle.
  - Inspiration only: never copy AWS or Microsoft branding. The product name is written **EasyBI**.

## Stack and layout
- `backend/` holds Spring Boot 4.2 on Java 25 (Maven wrapper), with:
  - Spring Security 7, Jackson 3 (`tools.jackson`), JdbcClient and Flyway: V1–V13 and V20–V35 on `main`
    (V28–V35 came from `feature/knowledge-prep`); V37, V38, V39, V41, V42 on the second-source work branch (local) (V36 and V40 unused so far). V14–V19 are unused gaps; never reuse them.
  - **Java text blocks drop leading spaces**, so `"... where x" + """\n and y"""` glues words together ("ewhere");
    start a concatenated SQL text block with `" " + """`. It caused a 500 twice.
  - Tests: Testcontainers 2 and JaCoCo (target 90% lines). `*IT` classes run under Failsafe.
  - Packages: identity, access, catalog, source, connection, connector(+dialect), ingest, datastore, dataset,
    query (with its formula language), report, dashboard, ai (ask, embedding, eval), conversation, library, feed,
    routine, home, workspace, audit, common, glossary, graph, profile, metadataio, virtualtable.
  - Neo4j 5 Community, through the official Java driver.
  - JSqlParser validates custom SQL.
  - The accuracy gold set is `backend/src/main/resources/eval/bpa_final_1.v1.json`.
  - **Build with `./mvnw clean`** after migrations are renamed. Otherwise a stale copy stays in `target/classes`
    and Flyway fails at startup.
  - `backend/README.md` documents every property, the AI providers, the connectors and the API.
- `frontend/` holds Angular 19 (standalone components, signals, CDK) with ngx-echarts, Karma unit tests and
  Playwright e2e.
  - `frontend/README.md` documents the shell, tokens and tests.
  - **Run Karma with `CI=1`**, or its webpack cache can grow to more than 12 GB.
- `docker-compose.yml` and `dev/keycloak/` are the **local dev** stack, including Neo4j on 127.0.0.1:57474 and
  57687. Their credentials are throw-away.
- `deploy/` holds the **server** stack: Dockerfiles, `docker-compose.prod.yml`, `nginx.conf`, the Keycloak realm
  template (`${VAR}` placeholders) and `initdb/`.
- `deploy.sh` is the one-command server deploy.

## Server deployment
- **Server:** Ubuntu 22.04, repository at `/root/CLAUDE_PROJECTS/easyBi`.
- **URL:** https://easybi.165-99-219-16.sslip.io. Caddy terminates TLS and proxies to `127.0.0.1:18080` (the web
  container).
  - The web container's nginx serves the app and proxies `/api`, `/oauth2`, `/login/oauth2` (backend) and
    `/auth` (Keycloak).
  - The Keycloak admin console is blocked publicly. Reach it through an SSH tunnel to `127.0.0.1:18180`.
- **The server is shared with other sites** (Caddy on 80/443, Qdrant, Python and Next.js apps).
  - Don't touch their Caddy blocks or ports.
  - EasyBI binds only to 127.0.0.1.
- **Commands:**
  - `./deploy.sh` builds and restarts everything from the current checkout.
  - The others are `./deploy.sh status | logs backend | creds | backup | down`.
- **The data store's query account** is `easybi_reader`, a non-superuser that `deploy.sh` creates in
  `easybi_data` (password `EASYBI_DATASTORE_READ_PASSWORD`, appended to `deploy/.env`). Custom SQL on imported
  data is refused while that account is privileged. The backend grants it every existing `conn_*` schema at startup.
- **Neo4j** runs in the server stack with no published port, a 768 MB memory limit and its own password.
  - `deploy.sh` appends missing new settings to an existing `deploy/.env` and never changes existing values. These
    are EASYBI_NEO4J_PASSWORD, EASYBI_GRAPH_SCOPE_SCHEMAS, EASYBI_AI_EMBEDDING_MODEL,
    EASYBI_AI_EMBEDDINGS_SCOPE_SCHEMAS and (blank) EASYBI_AI_METADATA_ENABLED, _PROVIDER, _BASE_URL, _API_KEY,
    _MODEL and _EMBEDDING_MODEL.
- **Secrets** live only in `deploy/.env` (mode 600, gitignored), which `deploy.sh` generates on first run. Losing
  `EASYBI_SECRET_KEY` makes stored connection passwords unreadable.
- **Demo users** are `bi.admin` (admin), `north.analyst` and `south.viewer`. The password is in `deploy/.env`;
  `./deploy.sh creds` prints it.
- **No source database is preconfigured on the server.** Add one in the app under **Data → Get data**, or set
  `EASYBI_SOURCE_*` in `deploy/.env`.
- **Images are built without tests.** Run the tests before deploying.

- **Deployed state (2026-12-13):** the server runs `main` @ a636cf6 (everything through the Power BI parity work,
  Flyway V37–V42 applied). Owner: "move everything to the server, including the business database, without bpa".
  - Backup first: `backups/easybi-20261213-090055.sql.gz` (pg_dumpall). The `easybi` database was then replaced by
    the cleaned laptop copy (one workspace, 16 datasets, 31 reports, 6 dashboards, 6 approved metric terms, 1,655
    embeddings, no bpa data); Keycloak and `easybi_data` were untouched.
  - The business source runs as a separate source container (name in the server memory, not here) (postgres:16-alpine, volume `easybi-impit-src`,
    network `easybi_default`, no published port, 512 MB) **outside the compose file**: `./deploy.sh down` does not
    stop it. EasyBI reads it as `easybi_reader` (SELECT only, `default_transaction_read_only`); `EASYBI_SOURCE_*`,
    `EASYBI_SOURCE_INCLUDE_SCHEMAS`, `EASYBI_GRAPH_SCOPE_SCHEMAS` and `EASYBI_AI_EMBEDDINGS_SCOPE_SCHEMAS` (all
    `public`) are set in `deploy/.env`; its admin password is in the same file.
  - AI is off on the server (no provider; the laptop's router is unreachable from it), so Ask and AI dashboards need
    a provider under Admin → AI settings. There is no embedding model on the server: Ask is keyword-only there.
    Email is off until SMTP is set. Server-only users (`user.test1`–`10`) are not members of the restored workspace.
- **Deployed state (2026-12-12, afternoon):** the server runs `main` @ d2e8f51: waves 6 and 7, Neo4j, the security
  fixes, FULL/CROSS/range joins, the `easybi_reader` account, the Keycloak CSS fix, two AI channels, Ask
  clarification, the look-back fix, Admin → AI settings, agentic Ask and knowledge preparation (Flyway V35; all 8
  migrations applied in 0.1 s). A database backup from just before it is in `backups/easybi-20261212-093942.sql.gz`.
  AI is still off on both channels.
  - Ten extra admin test users, `user.test1` to `user.test10` (PLATFORM_ADMIN + DATA_ADMIN), exist in the server's
    Keycloak only (not in the realm file). The owner chose their password; it is not recorded here.
  - Sign-in through Keycloak works end to end. Neo4j is healthy and the graph syncs.
  - The graph scope is blank (every schema); limit it with EASYBI_GRAPH_SCOPE_SCHEMAS once a large source is added.
  - AI is still off: there is no provider or key yet.
  - Local dev has no separate data-store read account, so custom SQL on imported data is refused there (409);
    the server uses `easybi_reader`, which `deploy.sh` creates.

## Git workflow
- **GitHub (`origin`):** https://github.com/SanzarRehman/easyBi is the source of truth. **The repository is
  public**: never commit secrets, customer data or server passwords.
- **The server folder is a plain `git clone` of GitHub.**
  - Update and redeploy with `./deploy.sh deploy --pull`.
  - The server pushes over SSH with a write deploy key (`/root/.ssh/easybi_github_deploy`, host alias
    `github-easybi`, set as origin's push URL). Push only `server/<topic>` branches; the owner merges into `main`.
- `deploy/.env` (the secrets) and `deploy/.deployed-commit` exist only on the server, are untracked, and must be
  kept if the folder is ever re-cloned.
- `main` is the integration branch.
- **Changes made on the server go on a new branch** (for example `server/<topic>`). Tell the owner the branch
  name so it can be reviewed and merged from the laptop.
- Commit messages follow `<type>: <description>`.
- Never commit `deploy/.env`, backups or `.specstory/`.

## How to verify
- **Backend:**
  - `cd backend && ./mvnw -B verify`. This needs Docker for Testcontainers.
  - Unit tests only: `./mvnw -o test`.
- **Frontend:**
  - Unit tests: `cd frontend && CI=1 npx ng test --no-watch --code-coverage`.
  - Build: `npx ng build`.
  - E2E: `npx playwright test`. This needs the app running on 4200 with the backend.
- **Local dev:**
  - `docker compose up -d` from the repo root starts Postgres on 55532 and Keycloak on 58180.
  - Start the backend with `--spring.profiles.active=dev` (port 8090), then `npx ng serve` in `frontend/`
    (4200, with a proxy to 8090).
  - **Playwright must use port 4200.** The dev Keycloak realm only accepts sign-in redirects to 4200 and 8090,
    so agents working in worktrees write specs and the main session runs them after merging.
  - After a backend change, run a scan (Data → Metadata scans) to refresh relationships, then rebuild the graph
    (Graph → Rebuild).

## Status (2026-12-11)
- **Done and verified:**
  - Identity, catalog (4,264 tables), access policies, workspaces, datasets, the secured query engine, reports,
    dashboards and AI (ask, explain, descriptions).
  - Home, conversations, library, spaces, feed and routines.
  - The redesign: rail, violet theme, logo.
  - Data connectors: live PostgreSQL, MySQL/MariaDB and SQL Server; imported CSV, Excel and REST API; plus the
    Get data and Connections UI.
  - **Wave 6:**
    - The business glossary, with a review workflow, versions, mappings, term chips and AI drafts.
    - The relationship registry (foreign keys, name inference, review), a Neo4j graph, join paths, lineage and
      impact, and the dataset publish guard.
    - Profiling for stewards, and retry of failed scan objects.
    - Metadata import/export with a dry run, then apply, plus history.
  - **Wave 7:**
    - Measure modifiers: % of total, running total, rank, previous period or last year, moving average.
    - HAVING filters, and top N with Others.
    - Calculated fields (27 functions), with validate and explain.
    - Report builder UI for all of these.
    - Custom SQL tables, and database copies (import mode) for joining different sources.
    - Hybrid retrieval with embeddings, the accuracy eval harness and pages, and ask-2 (two-step table choice,
      computed joins, clarification, the new query constructs).
  - **Security fixes and new dataset join kinds** (branch `server/security-fixes`, merged into `main` on
    2026-12-12; Flyway V25):
    - Range joins: `parent.col` BETWEEN `child.from` AND `child.to` (start inclusive, end exclusive unless
      `endInclusive`, a NULL end is open-ended) or <, <=, >, >=. Columns only; numbers or dates/timestamps.
    - FULL OUTER: both sides read as row-policy-filtered derived tables, then full-joined on keys. The FULL table
      must be a leaf and join on key columns only. Rejected (not emulated) on MySQL/MariaDB.
    - CROSS: capped by `easybi.dataset.cross-join-max-rows` (default 1,000; catalog estimate, else a capped count).
    - Range and CROSS joins are MANUAL, always unverified (each publish needs a reviewer's acknowledgement), get
      the fan-out warning on both sides, and their columns go through JOIN_KEY_RESTRICTED. The AI still emits only
      verified LEFT equality joins.
    - Bundles carry them; the manual-join dialog in the dataset builder offers FULL, CROSS and range conditions.
  - **Two AI channels, Ask clarification, look-back fix** (from `server/ask-clarification`, merged 2026-12-12):
    - The two AI channels (see Decisions).
    - Ask clarification end to end (Flyway V26, `ask_clarification`): the question, options and the verified
      paths behind them are stored, in the conversation when there is one. The user answers by clarification id
      and option index (never a path); only the owner can answer, only with an offered option. The chosen path
      goes to JoinPlanner, which uses it only while it is still verified; later questions in the conversation
      reuse it. Clarifications outside a conversation expire with the conversation retention.
    - Look-back measures (previous period, last year, moving average) read the date range widened by the
      look-back, with security applied, and the report's date filter applies to the output rows only.
- **Server testing:** the shared server only runs smoke tests (unit tests, the integration tests the change
  touches, `ng build`); full `verify` runs ran out of memory there. Run the full suites on the laptop or in CI.
  - `server/ask-clarification` smoke (2026-12-12): 360 backend unit tests, AskClarificationIT and LookBackQueryIT,
    the AI integration tests (one known order-dependent failure, GlossaryImportIT), frontend 1,324 tests on the AI
    channels part, and `ng build` on the merged branch. The full backend suite has not run on this branch.
- **Test results (2026-12-12, laptop, after merging `server/ai-settings-ui`):**
  - Backend `./mvnw clean verify`: 380 unit and 246 integration tests, about 93% line coverage.
    `SqlServerConnectorIT` is skipped on arm64.
  - Frontend: 1,348 unit tests, 97.05% line coverage.
  - Playwright: 52 passed, 2 skipped (the screenshot spec only runs with `E2E_SHOTS=1`).
- **Known gaps:**
  - Feed items have no connectionId. The DATA_REFRESH_FAILED link matches the connection by name.
  - The upload size limit for data imports isn't exposed by the API (the UI hard-codes 100 MB).
  - The scans page's "Source connection" card still reads `/api/source`.
  - The Home stylesheet is over its 6 kB budget (it's 9.3 kB).
  - Dataset validation reports only the first broken formula. Report-only formulas can't be used as filters.
  - Database copies always do a full refresh; there is no incremental refresh yet.
  - The connection view doesn't give a copy connection's source id; the UI matches it by key or name.
  - The dev Keycloak has no BI_DEVELOPER user; the e2e spec fakes that role in the UI only.
  - Each glossary e2e run leaves one deprecated "E2E Margin …" term, because approved terms can't be deleted.
  - Join kinds: the CROSS size cap is checked only when the dataset is saved (a table that grows later is not
    re-checked). A FULL-joined table can't have tables joined below it, and a query whose base table the user may
    not read at all returns nothing, even rows that only the FULL-joined side has. Range-join validity periods
    are not checked for overlaps (the builder only warns). No e2e spec covers the new join UI yet.
- **Still to do:**
  - **First real accuracy run (2026-12-12, local dev, 9Router at localhost:20128 -> GitHub Copilot `gh/gpt-4.1`,
    keyword-only retrieval, no embedding model):** 53 of 68 answered, and every answered query ran (100% valid).
    Table recall@k 0.73, tables chosen 0.42, exact definition 0.21, result match 0.33 (of 24 checked). Weakest:
    joins (recall@k 0.24) and ratio/CASE questions. 9 of the 15 errors were Copilot's "utility model" rate limit
    (q60–q68), 6 were invalid queries (formula misuse, duplicate names, wrong shape). Next: rerun q60–q68 when the
    quota resets, add an embedding model, try a stronger model, and improve join retrieval.
  - **Local embeddings (2026-12-12):** bge-m3 (1024 dims) in an Ollama container (`easybi-ollama`, 127.0.0.1:11434,
    volume `easybi-ollama`) on the metadata channel (OPENAI_COMPATIBLE, `http://localhost:11434/v1`). Index of
    1,651 objects built in 4.5 min; Ask is HYBRID. On 12 hard questions (q49 q50 q52 q53 q54 q58 q60 q62 q64 q66
    q67 q68) table recall@k rose from 0.49 to 0.61, and for the 6 join questions from 0.14 to 0.39. The model
    step of that run all failed on the Copilot utility-model rate limit; rerun it when the quota resets.
  - **Stronger models (2026-12-12, after the owner enabled them on Copilot):** gh/gpt-6.1-terra,
    gh/claude-sonnet-5.5, gh/gemini-4-hydrogen, gh/grok-4.7, gh/gpt-6-luna and others now answer. Reasoning
    models reject `temperature`: set temperature `omit`, token limit MAX_COMPLETION_TOKENS, max output 16000.
    Same 12 hard questions, HYBRID with bge-m3: **gpt-6.1-terra** 12/12 answered, 100% ran, table recall 0.76,
    definition score 0.65, exact 33%, about 20 s per question; **claude-sonnet-5.5** 12/12, 100% ran, table
    recall 0.82, definition 0.61, exact 33%, about 12 s. (gpt-4.1 keyword-only on these: 5 of 12 answered, definition 0.28 on those, the rest
    errors.) Weakest still: multi-hop joins (q49, q50, q52) and q62; retrieval recall@k on q52 and q66 is 0.
    Local dev now runs gh/gpt-6.1-terra. Earlier (before the plan change) only gpt-4.1 and gpt-4o worked; the
    oc/* and mmf/* providers fail inside 9Router;
    `gh/gpt-5.4-nano` streams even when not asked to, which EasyBI cannot read. The server cannot reach the
    laptop's localhost router.
  - **Agentic Ask (branch `feature/agentic-ask`, 2026-12-12, merged into `main` with knowledge prep):** owner: "it should be agentic,
    multiple loops, hops"; "data may leave, but careful about cost". When no dataset fits, the model explores the
    catalog in steps with read-only tools (search_tables, describe_tables with verified links, join_path,
    column_values, check, preview; up to 4 per step), then gives the usual path proposal. Joins are still only
    along verified paths; all tools run with the caller's security (hidden columns never sent, masked values
    never listed). Limits in `easybi.ai.agent.*`: 8 model calls, 3 source queries, 150k tokens, 180 s. Responses
    carry `agent` (the step trace and token counts); eval runs take `"agent": true|false`.
    - 12 hard questions, gpt-6.1-terra, keyword-only retrieval (Ollama removed when the disk filled):
      single pass (run 7, hybrid) def 0.65, tables 0.76; agent `agent-2` (run 10) 10 answered + 2
      clarifications, tables 0.83, def 0.64 overall and 0.77 on the answered ones. Joins improved most (q50
      0.22 to 0.89, q52 0 to 0.67, q53 0.5 to 0.75). Cost: about 5 model calls, 8 tool calls, 32k tokens and
      30 s per question.
    - **Open question for the owner:** q49 and q62 stop at a clarification because a variable reaches its
      execution by two verified paths (execution_id_ or proc_inst_id_). Should the agent pick among verified
      paths (shown as an assumption), or keep asking the user?
    - Not done yet: showing the trace in the Ask/Home UI, live progress, an embedding model again.
  - **Knowledge preparation (branch `feature/knowledge-prep`, 2026-12-12, on top of `feature/agentic-ask`, merged
    into `main` (fast-forward) on 2026-12-12; Flyway V28–V35, package `knowledge`, `ai/learn`, `metadataio/knowledge`, Knowledge page `/knowledge`):**
    1. Grounded descriptions: drafted from profiles, registry joins, reviewed same-named columns and glossary terms;
       table kind and grain, column role, unit and code meanings (only values seen in the data). Jobs profile first,
       stop at a token budget, refresh the search index.
    2. Review workspace: readiness per schema (0–100), one inbox ordered by usage with bulk approve/reject, one
       meaning per column name across tables, `aiUse` per schema, joins typed as text.
    3. Joins: checked against the data (share of values found), joins the names hide suggested from values, and
       the preferred path where Ask would have to ask.
    4. Ontology: term kind (concept, attribute, metric, filter), its table and checked formula, typed relations;
       Ask's glossary block uses them; projected into the graph.
    5. Documents (PDF, .docx, text) read by the metadata channel into quoted facts, reviewed then applied; impact.
    6. Adapting: each scan is compared with the last; new/changed/removed tables become KNOWLEDGE_CHANGE feed items;
       "Prepare" a schema in one step.
    7. Learning: thumbs on answers, steward review, verified examples shown to Ask (eval leaves them out unless
       `examples: true`).
    8. Knowledge packs: `GET /api/metadata/knowledge/export?connection=&schema=` and `POST .../knowledge/import`
       (dry run, apply, optional target `connection`), stewards only; UI on the metadata export/import pages.
    - Tests (2026-12-12, laptop): backend `./mvnw clean verify` 421 unit + 266 integration tests (1 skipped), 92.7%
      lines; frontend 1,469 unit tests, 97.25% lines; `ng build` OK. Playwright: 49 passed, 2 skipped; 3 specs
      fail locally only because AI is on there (they expect AI off). Proposed-dataset examples in packs have no
      test yet.
    - Table search ranks with `ts_rank_cd`: `ts_rank` scored a described table below its undescribed same-named
      copies (prefix words in the description lower it), so a reviewed table fell out of the picker's top 20.
      Ask's keyword retrieval (`CatalogRetriever`) still uses `ts_rank`; switch it only with an accuracy rerun.
    - Accuracy (run 11, same 12 hard questions, gpt-6.1-terra, agent, prompt agent-4, HYBRID with bge-m3, q60
      rerun as run 12 after a router failure): retrieval recall@k 0.75 (run 10: 0.49), tables 0.75 (0.83),
      definition 0.64 overall (0.64) and 0.76 on answered ones (0.77), 10 answered + 2 clarifications (q49, q62),
      3.9 model calls and 5.1 tool calls per question (5.0 and 8.1), about 31k tokens. q50 fell from 0.89 to 0.17.
      Nothing in the dev data is reviewed yet (only AI drafts, no preferred paths, no examples), so this measures
      drafts; preferred join paths (phase 3) are the steward's answer to the q49/q62 clarifications.
    - Embedding job (bge-m3) indexed 1,596 of 1,651 objects; 55 had nothing to embed.
  - **Second dev source (branch the second-source work branch (local), 2026-12-12, not pushed):** the owner's own business database
    (a local copy; owner approved sending it to the hosted model) replaced `bpa_final_1` in local dev: 134 tables,
    168 foreign keys. Its gold sets (44 questions, plus 20 complex) and the data stay outside the public repo
    (`~/EasyBi-local/eval`, loaded with EASYBI_AI_EVAL_GOLD_SET_DIR). gpt-6.1-terra, agent, examples off,
    result-checked:
    - AI drafts only: 38/44 and 14/20, about 20k and 37k tokens per question.
    - After a steward pass (18 joins approved, 3 rejected, one preferred path, 9 tables' descriptions saying which
      table is the source of truth and what codes mean) plus the fixes below: 41/44 and 18/20, same tokens.
    - Fixes on the branch: the metadata channel can go back to SHARED (key guard false positive); Ask joins a table
      to itself along a verified self relationship (prompt `ask-5`/`agent-5`; a manager's name); a preferred path
      also rules on longer paths through both tables (it applied only to that exact pair before).
    - **Binding metrics (`MetricCheck`):** when a question names an approved METRIC term with a rule, a proposed
      dataset must read the rule's table and measure its columns with its aggregate, with its row condition as a
      filter or inside a formula (columns are compared, not formula text). The first miss goes back to the model
      with the definitions; a second is accepted with a warning. A metric's table is always offered to the proposal
      step. Six business metrics are defined (receivables, collected, outstanding, payables, monthly costs,
      reassigned work orders). On the 15 questions naming them: 12 passed before and still pass, 2 were sent back
      and then passed, i31 and i49 now pass; c01, c20, i50 still miss.
    - A lone `sort` (or filter, measure ...) object is read as a list of one (was a repair round, about 10k tokens).
    - **Engine gap (c01):** two one-to-many facts joined to one parent (receivables and payables per work order)
      repeat each other's rows, so sums are overstated. The compiler only warns (fan-out). Fix: aggregate each
      fact branch on its own, then join (as Power BI and Looker do).
    - i50 depends on what "client company" means (the work order's `customer` text or the `clients` table, which
      links only through payment history): a question for the owner. c20's check was too strict and now accepts
      both readings.
    - Still missed besides those: an unrequested "active" filter (i25).
    - The full backend suite has not run on this branch yet.
  - **Power BI-style flow (branch the second-source work branch (local), 2026-12-13, owner: "fill the gaps ... behaviour like power bi
    ... make the flow fixed and professional"):** built by four agents in worktrees, merged and verified together.
    - **Multi-fact queries** (`query/MultiFact.java`): measures from tables in different one-to-many branches are
      aggregated per branch (each with its row security), combined with `UNION ALL` + group by on the dimensions,
      then modifiers, HAVING, top N run on the combined rows. Filters on another branch's table become `EXISTS`
      with its row policy; cases where that would change the meaning keep the join and the fan-out warning.
      Single-fact SQL is unchanged. Checked against SQL on the business source (overstated sums fixed).
    - **Set up data** (`/setup`, `setup/` package, `GET /api/setup/connections|status`): seven steps per connection
      and schema (connect, scan, describe, review, relationships, terms, ready) with states, counts and one next
      action; scan, prepare and join check run in place. Opens after a database connection is saved; links from
      Connections, Knowledge and a Home callout.
    - **One-step save** (`POST /api/ai/ask/save`): proposed dataset + report in one transaction; reuses a dataset
      saved from the same conversation (`ai_saved_dataset`, Flyway V37).
    - **Dashboards built with AI** (`/dashboards/ai`, `/api/ai/dashboards/plan|builds`): plan (one AI call, 4–8
      charts), user edits the plan, build job runs Ask per chart, saves, lays out (KPIs on top, two columns,
      tables full width); partial results, retry, cancel, token/time budget (`easybi.ai.dashboard.*`). Real run on
      the business source: 6/6 charts, about 142k tokens, KPIs match SQL.
    - **One shared dataset per build (2026-12-13, owner: "yes do it"):** a build's charts share a dataset, like a
      Power BI semantic model, so cross-filters reach every tile. The datasets earlier charts used are offered to
      Ask first (`askInBackground(..., shared)`, with a prompt line naming their base table), and a proposal with
      the same base table and LEFT equality joins is merged into the build's dataset (`ai/ask/DatasetMerge`, only
      additions; taken names become `name_2` and the chart's query is renamed; outcome EXTENDED). The dataset is
      named "<dashboard> data". Proposals from another base table still create a second dataset. Existing
      (curated) datasets are used as they are, never changed. Build list: `GET /api/ai/dashboards/builds`; the
      Dashboards page shows running builds, and a toast links the finished dashboard. Not yet tried on a live build.
    - **Interactions:** click a point to cross-filter the other tiles (chip, Ctrl/Cmd-click adds, Esc clears),
      date drill (year, quarter, month, day; drill mode, next level, up), right-click "Show details" (distinct
      rows, at most 500, security applied). APIs: dashboard run `crossFilters`/`drills`, report run `drill`,
      `POST /api/reports/{id}/details`. Filters on a field hidden from the caller are skipped, not a 403.
    - Tests (laptop): backend `./mvnw clean verify` 478 unit + 296 integration (1 skipped), 92.8% lines; frontend
      1,572 unit tests, 97.4% lines; `ng build` OK. Playwright 57 of 62 pass (data-sources spec updated for the
      setup flow); 3 fail only because they need hand-made state of the old dev database (security attributes
      `region`/`branch`, the "Open tasks check" routine, a dataset on `act_ru_task` for lineage), 2 skipped.
    - **E2E needs the Flowable dev source**: local dev now runs on the business source, so Playwright ran against a separate
      platform database (`easybi_e2e` on 55532, `EASYBI_DB_URL` override, standard dev source, then a full scan
      and graph rebuild). Neo4j is shared: rebuild the graph after switching back.
    - Ollama (bge-m3) was removed on the owner's request (2026-12-13); the metadata AI channel is OFF, so Ask is
      keyword-only locally and AI descriptions are off until the channel is set again (SHARED uses 9Router).
  - **Power BI / Quick parity (branch the second-source work branch (local), 2026-12-13, owner: "build according to the plan", the
    10-gap list):** built by agents in worktrees, merged and tested together. Details in the backend/frontend READMEs.
    1. **Sharing** (`share/`, V38): one dashboard or report with a user (VIEW, or EDIT for workspace members only;
       no groups exist), organisation links (token shown once, hash stored), "Shared with me" in Library. A
       share-only user reaches nothing else; a dashboard share runs its tiles only through the dashboard.
    2. **Export** (`export/`): Excel of a report or dashboard (one sheet per tile, About sheet, security as running,
       `easybi.export.max-rows`); tile CSV/Excel; PDF, PNG and print made in the browser (`html-to-image`, own PDF
       writer). A dashboard export from the viewer takes the page on screen; through the API without `pageId`, all pages.
    3. **Email** (`mail/`, `subscription/`, V39): SMTP under Admin → Email settings (password encrypted, env
       `EASYBI_MAIL_*`), subscriptions (hourly/daily/weekly/monthly; each recipient gets their own data; optional
       Excel), routine alert emails checked per recipient. Mailpit in the dev compose (SMTP 51025, UI 58025). Off on
       the server until SMTP is set. Subscriptions run the dashboard's first page only.
    4. **Matrix + conditional formatting**: `MATRIX` visual; totals/subtotals computed by the database
       (`QueryDefinition.totals`, `query/Subtotals.java`), also for the table total row; colour scales, rules, data
       bars, icons, KPI target colours.
    5. **Hierarchy drill + drill-through** (V41): dataset `hierarchies`, drill along them in reports/tiles/embeds;
       report option `drillThrough` and `GET /api/reports/{id}/drillthrough-targets`.
    6. **Dashboard pages** (V41): `layout {pages}` (old `{tiles}` read as "Page 1"), `RunRequest.pageId`.
    7. **Visuals**: GAUGE, FUNNEL, TREEMAP, WATERFALL, HEATMAP, MAP (Natural Earth GeoJSON bundled, loaded lazily).
    8. **Connectors** (V42): Oracle, Redshift, Snowflake live; BigQuery, Athena, Google Sheets imported. **None
       live-tested** (unit tests, fakes, local stubs only). The Snowflake driver adds about 95 MB to the image.
       Athena with the server's own AWS credentials needs `EASYBI_ATHENA_ALLOW_DEFAULT_CREDENTIALS=true`.
    9. **Embedding** (`embed/`): SECURE (signed in, same site only because the cookie is SameSite=Strict) and
       PUBLIC tokens (workspace admin, published items, required expiry, runs as the creator, re-checked each
       request, read-only); only `/embed/...` is frameable (nginx `auth_request` to `/api/embed/frame-policy`).
    10. **Reference lines, trend line, forecast** (Holt-Winters in `shared/charts/forecast.ts`).
    - Tests (laptop, targeted, never the full backend suite): backend 602 unit tests and every IT of the touched
      areas (about 140, all pass); frontend 1,862 unit tests pass; `ng build` OK. Not done: Playwright (a
      `delivery.spec.ts` is written but never run), no browser look at the new charts, maps, PDF output or embeds.
  - Improve the AI suggested-question heuristic; it should avoid ID columns.
  - Security review of waves 6 and 7 (2026-12-11): the five most serious findings are fixed and merged
    (custom SQL as superuser plus the `U&` and control-character bypasses, graph tooltip
    XSS, formula expansion DoS, edits of published datasets skipping the join guard, non-reviewers acknowledging
    joins). Still open from that review:
    - No Content-Security-Policy on the app shell.
    - Glossary hints in Ask aren't filtered by caller; a blank embeddings scope means every schema.
    - Copy policy link is written after the data commit.
    - Custom SQL warnings vanish after save, and renaming a column drops its policy.
    - Container memory limits (about 4.8 GB) are high for the shared 7.7 GB host.
  - A real AI provider: the owner chooses one and sets it under Admin → AI settings (or in `deploy/.env`), plus
    (optionally) a local model for the metadata channel.
  - Ask the owner about the default for tables without a row policy (ALLOW or DENY).

## Rules for working here
- Source databases are read-only. Never write to a customer source.
- Never hard-code secrets, and never print them in logs or API responses.
- Don't call any local or remote AI model unless the owner asks.
- Keep files small and organised by feature. Test-first, with 80% or more coverage (backend target 90%).
