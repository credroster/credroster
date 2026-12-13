#!/usr/bin/env bash
# Runs Credroster in the dev environment. Environment variables you set before the command reach the app, so
#   CREDROSTER_SECRET_STORES_AMBIENT_CREDENTIALS=false ./run-credroster.sh
# changes one setting for this run.
set -euo pipefail
cd "$(dirname "$0")/../../../server"
MISE="$(command -v mise || echo "$HOME/.local/bin/mise")"
export MICRONAUT_ENVIRONMENTS=dev
exec "$MISE" exec -- ./gradlew run "$@"
