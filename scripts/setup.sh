#!/usr/bin/env bash
# Creates local signing keys and random passwords. Both are gitignored. Safe to run again.
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
mkdir -p .dev
if [[ ! -f .dev/private.pem ]]; then
  openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out .dev/private.pem 2>/dev/null
  openssl pkey -in .dev/private.pem -pubout -out .dev/public.pem
  chmod 755 .dev && chmod 644 .dev/public.pem
fi
if [[ ! -f .env ]]; then
  for name in POSTGRES_PASSWORD LEDGER_DB_PASSWORD ACTIVITY_DB_PASSWORD GRAFANA_PASSWORD; do
    echo "$name=$(openssl rand -hex 16)"
  done > .env
fi
echo "Ready. Next: docker compose up --build -d --wait"
