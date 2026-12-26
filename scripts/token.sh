#!/usr/bin/env bash
# Prints a one-hour local token. Usage: scripts/token.sh <user> [CUSTOMER|OPERATOR]
# Stands in for a real identity provider, which is what would sign tokens in production.
set -euo pipefail
cd "$(dirname "$0")/.."
b64() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
now=$(date +%s)
header=$(printf '{"alg":"RS256","typ":"JWT"}' | b64)
claims=$(printf '{"sub":"%s","iss":"ledgerflow-dev","aud":"ledgerflow","roles":["%s"],"iat":%d,"exp":%d}' \
  "$1" "${2:-CUSTOMER}" "$now" $((now + 3600)) | b64)
signature=$(printf '%s.%s' "$header" "$claims" | openssl dgst -sha256 -sign .dev/private.pem -binary | b64)
echo "$header.$claims.$signature"
