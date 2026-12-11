#!/bin/sh
# Runs once, when the platform database volume is first created.
# easybi       platform metadata (created by POSTGRES_DB)
# easybi_data  managed data store for CSV / Excel / REST API imports
# keycloak     Keycloak's own database
set -e
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<-SQL
  CREATE DATABASE easybi_data OWNER "$POSTGRES_USER";
  CREATE DATABASE keycloak OWNER "$POSTGRES_USER";
SQL
