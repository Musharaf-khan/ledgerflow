#!/usr/bin/env bash
# Walks through the main features against the running services.
set -euo pipefail
cd "$(dirname "$0")/.."; source scripts/lib.sh
alice=$(scripts/token.sh alice); bob=$(scripts/token.sh bob); operator=$(scripts/token.sh ops OPERATOR)
from=$(open_account "$alice" Checking); to=$(open_account "$bob" Savings)

echo "1. Operator deposits \$100.00 for Alice";  deposit "$operator" "$from" 10000; echo
echo "2. Alice sends Bob \$25.00";               key=$(uuidgen); first=$(KEY=$key transfer "$alice" "$from" "$to" 2500); echo "$first"
echo "3. The same request again: same transfer id, no second payment"; KEY=$key transfer "$alice" "$from" "$to" 2500; echo
echo "4. Alice tries to send \$999.00";          transfer "$alice" "$from" "$to" 99900 || true; echo
echo "5. Bob tries to spend Alice's money";      transfer "$bob" "$from" "$to" 100 || true; echo
echo "6. Operator reverses the transfer";        call "$operator" POST "$LEDGER/transfers/$(echo "$first" | field id)/reversal"; echo
echo "7. Alice's balance";                       call "$alice" GET "$LEDGER/accounts/$from"; echo
echo "8. Alice's activity, built from Kafka events (deposit, transfer, reversal)"
for _ in $(seq 30); do
  history=$(call "$alice" GET "$ACTIVITY/activity/$from")
  [[ $(echo "$history" | grep -o entryId | wc -l) -eq 3 ]] && break
  sleep 1
done
echo "$history"
[[ $(echo "$history" | grep -o entryId | wc -l) -eq 3 ]] || { echo "Activity did not arrive"; exit 1; }
echo "9. Every balance checked against the ledger entries"; call "$operator" GET "$LEDGER/admin/reconciliation"; echo
