#!/usr/bin/env bash
# Demo flow against a running dev instance (docker compose up). Requires curl and jq.
set -euo pipefail
BASE=${BASE:-http://localhost:8080/api/v1}
login() { curl -s -X POST "$BASE/auth/login" -H 'Content-Type: application/json' -d "{\"username\":\"$1\",\"password\":\"$2\"}" | jq -r .accessToken; }
ALICE=$(login alice 'Alice@AltBank1'); BOB=$(login bob 'Bob@AltBank1')
call() { curl -s -i -X POST "$BASE/transactions/$1" -H "Authorization: Bearer $2" -H 'Content-Type: application/json' -d "$3" | sed -n '1p;/Idempotent-Replay/p;$p'; }

echo "== 1. transfer Rs 2,500 alice -> bob (ID DEMO-TRF-$$)"
BODY="{\"transactionId\":\"DEMO-TRF-$$\",\"sourceAccount\":\"ALT1000000001\",\"destinationAccount\":\"ALT1000000003\",\"amount\":2500.00,\"channel\":\"MOBILE_BANKING\"}"
call transfer "$ALICE" "$BODY"
echo "== 2. same request again (idempotent replay, balance must not change twice)"
call transfer "$ALICE" "$BODY"
echo "== 3. insufficient balance"
call withdraw "$ALICE" "{\"transactionId\":\"DEMO-WD-$$\",\"sourceAccount\":\"ALT1000000001\",\"amount\":99999,\"channel\":\"ATM\"}"
echo "== 4. IDOR attempt: alice debits bob's account (expect 403)"
call withdraw "$ALICE" "{\"transactionId\":\"DEMO-IDOR-$$\",\"sourceAccount\":\"ALT1000000003\",\"amount\":10,\"channel\":\"ATM\"}"
echo "== 5. inactive account (bob's ALT1000000004)"
call deposit "$BOB" "{\"transactionId\":\"DEMO-INACT-$$\",\"destinationAccount\":\"ALT1000000004\",\"amount\":10,\"channel\":\"ATM\"}"
echo "== balances"
curl -s "$BASE/accounts/mine" -H "Authorization: Bearer $ALICE" | jq -c '.[]|{accountNumber,balance}'
