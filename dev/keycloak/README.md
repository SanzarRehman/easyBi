# Dev Keycloak realm (LOCAL DEVELOPMENT ONLY)

`easybi-realm.json` is imported by the `keycloak` service in `../../docker-compose.yml` (http://localhost:58180).
Every password and secret in it is a throw-away value for this container.

| User | Password | Keycloak roles | Groups | `branch` attribute |
|---|---|---|---|---|
| bi.admin | Password-123! | PLATFORM_ADMIN, DATA_ADMIN | | |
| north.analyst | Password-123! | ANALYST | /regions/NORTH | B001, B002 |
| south.viewer | Password-123! | VIEWER | /regions/SOUTH | B101 |

Client `easybi-web` (secret `easybi-dev-secret`) puts `roles`, `groups` and `branch` claims in the ID token,
which is what EasyBi reads for roles and for row-level security attributes.
Keycloak admin console: http://localhost:58180/admin (admin / keycloak-local).
