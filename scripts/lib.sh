# Shared by the demo and outage scripts.
LEDGER=http://localhost:8080/api/v1
ACTIVITY=http://localhost:8081/api/v1
field() { python3 -c "import json,sys; print(json.load(sys.stdin)['$1'])"; }
call() { # call <token> <method> <url> [json]
  curl -sS --fail-with-body --max-time 20 -X "$2" "$3" -H "Authorization: Bearer $1" \
    -H "Idempotency-Key: ${KEY:-$(uuidgen)}" -H 'Content-Type: application/json' ${4:+-d "$4"}
}
open_account() { call "$1" POST $LEDGER/accounts "{\"name\":\"$2\",\"currency\":\"USD\"}" | field id; }
deposit() { call "$1" POST $LEDGER/deposits "{\"destinationAccountId\":\"$2\",\"amountMinor\":$3,\"currency\":\"USD\"}"; }
transfer() { call "$1" POST $LEDGER/transfers "{\"sourceAccountId\":\"$2\",\"destinationAccountId\":\"$3\",\"amountMinor\":$4,\"currency\":\"USD\"}"; }
sql() { docker compose exec -T postgres psql -U postgres -d "$1" -tAc "$2"; }
