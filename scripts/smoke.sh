#!/usr/bin/env bash
# Builds and starts the full stack, runs one escrow end to end over HTTP, reconciles, then tears down.
set -euo pipefail

base="http://localhost:${APP_PORT:-8080}"
key="${LEDGER_API_KEY:-local-dev-key}"

docker compose up -d --build --wait
trap 'docker compose down -v' EXIT

api() { # api PATH [JSON]
  curl -fsS -X POST "$base$1" -H "X-Api-Key: $key" -H "Idempotency-Key: $(uuidgen)" \
    -H 'Content-Type: application/json' -d "${2:-{\}}"
}
field() { sed -E "s/.*\"$1\":\"?([^\",}]*).*/\1/"; }

curl -fsS "$base/actuator/health" | grep -q '"status":"UP"'
buyer="$(api /api/accounts '{"name":"Smoke buyer"}' | field id)"
seller="$(api /api/accounts '{"name":"Smoke seller"}' | field id)"
api /api/deposits "{\"accountId\":\"$buyer\",\"amount\":5000}" >/dev/null
escrow="$(api /api/escrows "{\"buyerAccountId\":\"$buyer\",\"sellerAccountId\":\"$seller\",\"amount\":5000}" | field id)"
for action in fund ship deliver release; do api "/api/escrows/$escrow/$action" >/dev/null; done
curl -fsS "$base/api/accounts/$seller" -H "X-Api-Key: $key" | grep -q '"balance":5000'
api /api/reconciliations | grep -q '"drifts":\[\]'

echo "smoke test passed: escrow funded, shipped, delivered and released; reconciliation clean"
