#!/usr/bin/env bash
# Loads stubs.json into WireMock (replacing what is there) and clears its request journal.
set -euo pipefail
cd "$(dirname "$0")"
WIREMOCK="${WIREMOCK:-http://localhost:8089}"
curl -fsS -X POST "$WIREMOCK/__admin/mappings/reset" >/dev/null
curl -fsS -X POST "$WIREMOCK/__admin/mappings/import" -H 'Content-Type: application/json' -d @stubs.json >/dev/null
curl -fsS -X DELETE "$WIREMOCK/__admin/requests" >/dev/null
echo "stubs loaded: $(curl -fsS "$WIREMOCK/__admin/mappings" | jq '.meta.total') mappings"
