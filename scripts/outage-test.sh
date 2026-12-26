#!/usr/bin/env bash
# Stops Kafka and force-kills the ledger service while events are waiting, then checks nothing was lost.
set -euo pipefail
cd "$(dirname "$0")/.."; source scripts/lib.sh
N=${1:-100}
alice=$(scripts/token.sh "outage-$(uuidgen)"); operator=$(scripts/token.sh ops OPERATOR)
from=$(open_account "$alice" From); to=$(open_account "$alice" To)
deposit "$operator" "$from" 1000000 > /dev/null
pay() { for _ in $(seq "$1"); do transfer "$alice" "$from" "$to" 100 > /dev/null; done; }

echo "Kafka up: sending $N transfers";      pay "$N"
echo "Stopping Kafka";                      docker compose stop -t 5 kafka 2> /dev/null
echo "Kafka down: sending $N transfers";    pay "$N"
echo "Events waiting: $(sql ledger 'SELECT count(*) FROM outbox_events WHERE published_at IS NULL')"
echo "Force-killing the ledger service";    docker compose kill ledger-service 2> /dev/null
echo "Restarting both";                     docker compose up -d --wait kafka ledger-service 2> /dev/null
started=$(date +%s)

expected=$((4 * N + 1)) # two entries per transfer, plus Alice's side of the deposit
query="SELECT count(*) FROM activity_entries WHERE account_id IN ('$from', '$to')"
until [[ $(sql activity "$query") -ge $expected ]]; do
  (( $(date +%s) - started < 90 )) || { echo "FAILED: activity has $(sql activity "$query") of $expected entries"; exit 1; }
  sleep 1
done
echo "Caught up $(( $(date +%s) - started )) s after both were running again"

recorded=$(sql activity "$query")
ledger=$(call "$alice" GET "$LEDGER/accounts/$from" | field balanceMinor)
activity=$(call "$alice" GET "$ACTIVITY/activity/$from?limit=1" | python3 -c 'import json,sys; print(json.load(sys.stdin)[0]["balanceAfterMinor"])')
healthy=$(call "$operator" GET "$LEDGER/admin/reconciliation" | field healthy)
echo "Entries expected $expected, recorded $recorded. Balance in ledger $ledger, in activity $activity. Reconciles: $healthy"
[[ $recorded == "$expected" && $ledger == "$activity" && $ledger == $((1000000 - 200 * N)) && $healthy == True ]] && echo PASSED || { echo FAILED; exit 1; }
