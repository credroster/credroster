#!/usr/bin/env bash
# Shows what WireMock received, newest last: method, path, and which key (the Authorization header).
set -euo pipefail
WIREMOCK="${WIREMOCK:-http://localhost:8089}"
curl -fsS "$WIREMOCK/__admin/requests" | jq -r '
  .requests | reverse[]
  | "\(.request.loggedDateString)  \(.request.method) \(.request.url)  \(.request.headers.Authorization // "-")  -> \(.response.status)"'
