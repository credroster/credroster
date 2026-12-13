#!/usr/bin/env bash
# Prints an access token for the pretend workload, as its platform would give it (Keycloak, client credentials grant).
#   ./get-oidc-token.sh            prints the token
#   ./get-oidc-token.sh --claims   prints its claims instead
set -euo pipefail
cd "$(dirname "$0")/terraform"
TOKEN_ENDPOINT=$(terraform output -raw token_endpoint)
CLIENT_ID=$(terraform output -raw client_id)
CLIENT_SECRET=$(terraform output -raw client_secret)
token=$(curl -fsS -X POST "$TOKEN_ENDPOINT" -d grant_type=client_credentials -d "client_id=$CLIENT_ID" \
  -d "client_secret=$CLIENT_SECRET" | jq -r .access_token)
if [ "${1:-}" = "--claims" ]; then
  cut -d. -f2 <<<"$token" | tr '_-' '/+' | base64 -d 2>/dev/null | jq .
else
  echo "$token"
fi
