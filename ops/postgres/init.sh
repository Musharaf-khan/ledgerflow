#!/bin/bash
# Each service gets its own database and login, so neither can read the other's tables.
set -euo pipefail
for service in ledger activity; do
  password_var="${service^^}_DB_PASSWORD"
  psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -v name="$service" -v password="${!password_var}" <<'SQL'
CREATE USER :"name" PASSWORD :'password';
CREATE DATABASE :"name" OWNER :"name";
REVOKE CONNECT ON DATABASE :"name" FROM PUBLIC;
SQL
done
