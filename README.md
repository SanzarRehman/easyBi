# easyBi

EasyBI is an AI-first business intelligence platform: Power BI-style reports and dashboards, with AI built in.
It is designed for databases with thousands of tables.

- `backend/`: Spring Boot 4 / Java 25 API. See [backend/README.md](backend/README.md).
- `frontend/`: Angular 19 web app. See [frontend/README.md](frontend/README.md).
- `deploy.sh` and `deploy/`: one-command Docker deployment behind a TLS reverse proxy.
- `memory.md`: project decisions, status and how to work on the project.

Local development: `docker compose up -d` starts the database and Keycloak. Then run the backend with
`--spring.profiles.active=dev` and `npx ng serve` in `frontend/`. All credentials in this repository are throw-away
values for local development only.
