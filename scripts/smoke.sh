#!/usr/bin/env bash
# Runs the README walkthrough against a running stack and checks every answer.
#   docker compose up -d --build --wait && scripts/smoke.sh
set -euo pipefail

BASE=${BASE:-http://localhost:8080}
json='Content-Type: application/json'
fail() { echo "FAIL: $*" >&2; exit 1; }

token() {
  curl -sf -X POST "$BASE/v1/demo/tokens" -H "$json" \
    -d "{\"subject\":\"$1\",\"scopes\":$2}" | jq -r .accessToken
}

# The service has no compose healthcheck, so wait for it here.
for _ in $(seq 1 90); do
  curl -sf "$BASE/actuator/health" > /dev/null && break
  sleep 2
done
curl -sf "$BASE/actuator/health" > /dev/null || fail "service never became healthy"

echo "1. no token is refused"
code=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/v1/accounts/$(uuidgen)")
[ "$code" = 401 ] || fail "expected 401 without a token, got $code"

SENDER=$(token smoke-sender '["payments:read","payments:write"]')
REVIEWER=$(token smoke-reviewer '["payments:review"]')

echo "2. open and fund two accounts"
ALICE=$(curl -sf -X POST "$BASE/v1/accounts" -H "Authorization: Bearer $SENDER" -H "$json" \
  -d "{\"reference\":\"alice-$RANDOM$RANDOM\",\"currency\":\"KES\"}" | jq -r .id)
BOB=$(curl -sf -X POST "$BASE/v1/accounts" -H "Authorization: Bearer $SENDER" -H "$json" \
  -d "{\"reference\":\"bob-$RANDOM$RANDOM\",\"currency\":\"KES\"}" | jq -r .id)
curl -sf -X POST "$BASE/v1/accounts/$ALICE/funding" -H "Authorization: Bearer $SENDER" -H "$json" \
  -H "Idempotency-Key: $(uuidgen)" -d '{"amountMinor":100000,"currency":"KES"}' > /dev/null

echo "3. the same transfer sent twice moves money once"
KEY=$(uuidgen)
body="{\"sourceAccount\":\"$ALICE\",\"targetAccount\":\"$BOB\",\"amountMinor\":2500,\"currency\":\"KES\"}"
send() {
  curl -sf -X POST "$BASE/v1/transfers" -H "Authorization: Bearer $SENDER" -H "$json" \
    -H "Idempotency-Key: $KEY" -d "$body" -D - -o /dev/null | tr -d '\r' | awk -F': ' 'tolower($1)=="idempotent-replay"{print $2}'
}
[ "$(send)" = false ] || fail "first send should not be a replay"
[ "$(send)" = true ] || fail "second send should be a replay"
balance=$(curl -sf "$BASE/v1/accounts/$ALICE" -H "Authorization: Bearer $SENDER" | jq .balanceMinor)
[ "$balance" = 97500 ] || fail "expected 97500, got $balance"

echo "4. the sender cannot approve its own held payments"
code=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/v1/transfers?status=HELD_FOR_REVIEW" \
  -H "Authorization: Bearer $SENDER")
[ "$code" = 403 ] || fail "expected 403 for the sender on the queue, got $code"
curl -sf "$BASE/v1/transfers?status=HELD_FOR_REVIEW&limit=5" -H "Authorization: Bearer $REVIEWER" \
  | jq -e 'has("items") and has("nextCursor")' > /dev/null || fail "queue page shape"

echo "5. the transfer reached Kafka"
TRANSFER=$(curl -sf -X POST "$BASE/v1/transfers" -H "Authorization: Bearer $SENDER" -H "$json" \
  -H "Idempotency-Key: $KEY" -d "$body" | jq -r .id)
events=$(docker compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic pesabook.transfers --from-beginning \
  --property print.key=true --timeout-ms 15000 2>/dev/null || true)
echo "$events" | grep "^$TRANSFER" | grep -q '"type":"transfer.posted"' \
  || fail "no transfer.posted event for $TRANSFER"

echo "6. a client past its limit gets 429"
HASTY=$(token "smoke-hasty-$RANDOM" '["payments:read"]')
last=
for _ in $(seq 1 125); do
  last=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/v1/accounts/$ALICE" -H "Authorization: Bearer $HASTY")
done
[ "$last" = 429 ] || fail "expected 429 after 125 requests, got $last"

echo "all checks passed"
