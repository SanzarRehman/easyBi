# EasyBI – project memory (read this first)

Shared notes so any Claude session (laptop or server) can continue the work. Keep it current: update it at the
end of a work session, in the same commit as the code. Never write passwords, keys or tokens here.

## What it is
EasyBI is an AI-first BI platform, "Power BI-style, but with AI", built for databases with thousands of tables.
The original spec is `enterprise_bi_platform_brd_prd.md`. The owner changed its scope; the decisions below win
over the BRD.

## Decisions made by the owner
- **Priorities:** AI and the visual report and dashboard builder come first. Catalog and governance are plumbing.
  Neo4j, the business glossary and approval workflows from the BRD are deferred.
- **Source data:** PostgreSQL first. Connectors also cover MySQL/MariaDB and SQL Server (queried live), plus CSV,
  Excel and REST API (imported into a managed Postgres store, `easybi_data`).
- **Identity:** Keycloak via OIDC (the backend-for-frontend pattern, using a session cookie). A LOCAL password
  mode exists for tests.
- **Row and column security** is configurable. Admins define attributes and row/column policies, with column
  HIDE or MASK. Nothing is hard-coded.
  - **Open question for the owner:** tables without a row policy default to ALLOW (configurable to DENY).
- **AI:** OpenAI, Google Gemini (the native **Interactions API**, `POST /{v1|v1beta}/interactions`) or any
  self-hosted OpenAI-compatible server. Chosen by configuration. Off by default.
- **Look and feel:**
  - Features inspired by AWS Quick: chat-first Home, Spaces, Library, Feed, Routines.
  - A Power BI-style left rail with large icons.
  - Violet theme, with a logo that is a gradient rounded square, rising bars and an AI sparkle.
  - Inspiration only: never copy AWS or Microsoft branding. The product name is written **EasyBI**.

## Stack and layout
- `backend/` holds Spring Boot 4.2 on Java 25 (Maven wrapper), with:
  - Spring Security 7, Jackson 3 (`tools.jackson`), JdbcClient and Flyway (V1–V11).
  - Tests: Testcontainers 2 and JaCoCo (target 90% lines). `*IT` classes run under Failsafe.
  - Packages: identity, access, catalog, source, connection, connector(+dialect), ingest, datastore, dataset,
    query, report, dashboard, ai, conversation, library, feed, routine, home, workspace, audit, common.
  - `backend/README.md` documents every property, the AI providers, the connectors and the API.
- `frontend/` holds Angular 19 (standalone components, signals, CDK) with ngx-echarts, Karma unit tests and
  Playwright e2e.
  - `frontend/README.md` documents the shell, tokens and tests.
  - **Run Karma with `CI=1`**, or its webpack cache can grow to more than 12 GB.
- `docker-compose.yml` and `dev/keycloak/` are the **local dev** stack. Their credentials are throw-away.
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
- **Secrets** live only in `deploy/.env` (mode 600, gitignored), which `deploy.sh` generates on first run. Losing
  `EASYBI_SECRET_KEY` makes stored connection passwords unreadable.
- **Demo users** are `bi.admin` (admin), `north.analyst` and `south.viewer`. The password is in `deploy/.env`;
  `./deploy.sh creds` prints it.
- **No source database is preconfigured on the server.** Add one in the app under **Data → Get data**, or set
  `EASYBI_SOURCE_*` in `deploy/.env`.
- **Images are built without tests.** Run the tests before deploying.

- **Deployed state (2026-12-11):** the server runs `main`, including the data-sources UI.
  - Sign-in through Keycloak was tested end to end as bi.admin.
  - The old `deploy/stable-ui` branch was a temporary workaround and is no longer used.

## Git workflow
- **GitHub (`origin`):** https://github.com/SanzarRehman/easyBi is the source of truth. **The repository is
  public**: never commit secrets, customer data or server passwords.
- **The server folder is a plain `git clone` of GitHub.**
  - Update and redeploy with `./deploy.sh deploy --pull`.
  - The server has no GitHub push credentials. To push a server branch, set up a deploy key or token first;
    otherwise the owner fetches the branch from the server over SSH.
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

## Status (2026-12-11)
- **Done and verified:**
  - Identity, catalog (4,264 tables), access policies, workspaces, datasets, the secured query engine, reports,
    dashboards and AI (ask, explain, descriptions).
  - Home, conversations, library, spaces, feed and routines.
  - The redesign: rail, violet theme, logo.
  - Data connectors: live PostgreSQL, MySQL/MariaDB and SQL Server; imported CSV, Excel and REST API; plus the
    Get data and Connections UI.
- **Test results:**
  - Backend `./mvnw verify`: 161 unit and 144 integration tests, 91.6% line coverage. `SqlServerConnectorIT` is
    skipped on arm64.
  - Frontend: 844 unit tests, 96% line coverage.
  - Playwright: 37 passed, 2 skipped (the screenshot spec only runs with `E2E_SHOTS=1`).
- **Known gaps:**
  - Feed items have no connectionId. The DATA_REFRESH_FAILED link matches the connection by name.
  - `catalogTableId` can be null right after an import.
  - The upload size limit isn't exposed by the API (the UI hard-codes 100 MB).
  - The scans page's "Source connection" card still reads `/api/source`.
  - The Home stylesheet is over its 6 kB budget (it's 9.3 kB).
- **Still to do:**
  - Improve the AI suggested-question heuristic; it should avoid ID columns.
  - An independent security and code review.
  - A real AI provider: the owner chooses one and sets the key in `deploy/.env`.
  - Ask the owner about the default for tables without a row policy (ALLOW or DENY).

## Rules for working here
- Source databases are read-only. Never write to a customer source.
- Never hard-code secrets, and never print them in logs or API responses.
- Don't call any local or remote AI model unless the owner asks.
- Keep files small and organised by feature. Test-first, with 80% or more coverage (backend target 90%).
