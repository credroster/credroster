#!/usr/bin/env bash
# Starts the local services the scenarios use and waits until they answer.
set -euo pipefail
cd "$(dirname "$0")/../../.."

docker compose -f docs/dev/docker-compose.deps.yaml up -d postgres openbao keycloak
docker compose -f docs/testing/09-provider-api-key/docker-compose.yaml up -d

wait_for() { # name url
  printf 'waiting for %s ' "$1"
  for _ in $(seq 1 60); do
    if curl -fsS -o /dev/null "$2" 2>/dev/null; then echo "ok"; return 0; fi
    printf '.'; sleep 2
  done
  echo "not answering: $2" >&2; return 1
}

wait_for OpenBao  http://localhost:8200/v1/sys/health
wait_for Keycloak http://localhost:8180/realms/master
wait_for WireMock http://localhost:8089/__admin/health
docker exec credroster-postgres pg_isready -U postgres >/dev/null && echo "Postgres ok"
echo "Next: CREDROSTER_SETUP_ADMIN_EMAIL=you@example.com mise run keycloak-setup, then ./docs/testing/00-environment/run-credroster.sh"
