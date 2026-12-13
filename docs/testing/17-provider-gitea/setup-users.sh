#!/usr/bin/env bash
# Creates the two Gitea users the scenario needs in the compose Gitea (alice, an admin, and bob), if they do not exist.
#   ./setup-users.sh                      (container credroster-gitea; GITEA_CONTAINER changes it)
set -euo pipefail
CONTAINER="${GITEA_CONTAINER:-credroster-gitea}"
PASSWORD="${GITEA_PASSWORD:-Passw0rd!x}"

create() { # username email [--admin]
  if docker exec -u git "$CONTAINER" gitea admin user create --username "$1" --password "$PASSWORD" \
      --email "$2" --must-change-password=false ${3:-} >/dev/null 2>&1; then
    echo "created $1"
  else
    echo "$1 exists (or could not be created: check 'docker logs $CONTAINER')"
  fi
}
create alice alice@example.com --admin
create bob bob@example.com
echo "Both users have the password: $PASSWORD"
