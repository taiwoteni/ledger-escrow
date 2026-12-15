#!/usr/bin/env bash
# Loads demo data through the API (so every balance has journal entries behind it).
# Needs the stack running: make up && make seed
set -euo pipefail

base="http://localhost:${APP_PORT:-8080}"
key="${LEDGER_API_KEY:-local-dev-key}"

api() {
  curl -fsS -X POST "$base$1" -H "X-Api-Key: $key" -H "Idempotency-Key: $(uuidgen)" \
    -H 'Content-Type: application/json' -d "${2:-{\}}"
}
field() { sed -E "s/.*\"$1\":\"?([^\",}]*).*/\1/"; }

ada="$(api /api/accounts '{"name":"Ada (buyer)"}' | field id)"
kemi="$(api /api/accounts '{"name":"Kemi (seller)"}' | field id)"
tobi="$(api /api/accounts '{"name":"Tobi"}' | field id)"
api /api/deposits "{\"accountId\":\"$ada\",\"amount\":2500000}" >/dev/null
api /api/deposits "{\"accountId\":\"$tobi\",\"amount\":800000}" >/dev/null
api /api/transfers "{\"fromAccountId\":\"$tobi\",\"toAccountId\":\"$ada\",\"amount\":150000}" >/dev/null

released="$(api /api/escrows "{\"buyerAccountId\":\"$ada\",\"sellerAccountId\":\"$kemi\",\"amount\":1200000}" | field id)"
for action in fund ship deliver release; do api "/api/escrows/$released/$action" >/dev/null; done
disputed="$(api /api/escrows "{\"buyerAccountId\":\"$ada\",\"sellerAccountId\":\"$kemi\",\"amount\":400000}" | field id)"
for action in fund ship dispute; do api "/api/escrows/$disputed/$action" >/dev/null; done

cat <<OUT
Seeded. Amounts are in minor units (kobo).
  Ada  (buyer)   $ada
  Kemi (seller)  $kemi
  Tobi           $tobi
  Escrow released  $released
  Escrow disputed  $disputed
Try: curl -H "X-Api-Key: $key" $base/api/escrows/$disputed
OUT
