#!/usr/bin/env bash
# What a workload does: get its platform's token and read a credential with it, in one call.
#   ./read.sh <spec key> [policy name]
set -euo pipefail
CREDROSTER="${CREDROSTER:-http://localhost:9091}"
SPEC="${1:?usage: read.sh <spec key> [policy name]}"
POLICY="${2:-}"
here="$(dirname "$0")"

oidc=$("$here/get-oidc-token.sh")
url="$CREDROSTER/api/v1/credentials/$SPEC${POLICY:+?policy=$POLICY}"
answer=$(curl -sS -w '\n%{http_code}' -H "Authorization: Bearer $oidc" "$url")
status=$(tail -n1 <<<"$answer"); json=$(sed '$d' <<<"$answer")
echo "read $SPEC: HTTP $status"
if [ "$status" = 200 ]; then jq '{specKey, value, verification}' <<<"$json"; else jq . <<<"$json"; exit 1; fi
