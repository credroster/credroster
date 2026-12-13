#!/bin/sh
# Runs a persistent OpenBao for local development and makes it behave like dev mode:
#   - on first start: initialise with a single unseal key, enable KV v2 at secret/, and create a root token with the
#     fixed id $OPENBAO_DEV_ROOT_TOKEN (default "root"), so Credroster's dev settings keep working;
#   - on every start: unseal with the stored key.
# The unseal key and initial root token are kept next to the data in /openbao/file/dev-init.txt. This is for local
# development only: anyone with the volume has the keys.
set -u

export BAO_ADDR=http://127.0.0.1:8200
DEV_TOKEN="${OPENBAO_DEV_ROOT_TOKEN:-root}"
INIT_FILE=/openbao/file/dev-init.txt

bao server -config=/openbao/dev/config.hcl &
server=$!
trap 'kill -TERM "$server" 2>/dev/null; wait "$server"; exit 0' TERM INT

# bao status exits 0 when unsealed, 2 when sealed and 1 while the server is not answering yet.
while :; do
  bao status >/dev/null 2>&1
  [ $? -ne 1 ] && break
  sleep 1
done

first_start=false
if [ ! -s "$INIT_FILE" ]; then
  bao operator init -key-shares=1 -key-threshold=1 > "$INIT_FILE" || { echo "openbao init failed" >&2; exit 1; }
  chmod 600 "$INIT_FILE"
  first_start=true
fi

unseal_key=$(awk -F': ' '/^Unseal Key 1:/ {print $2}' "$INIT_FILE")
initial_root=$(awk -F': ' '/^Initial Root Token:/ {print $2}' "$INIT_FILE")
bao operator unseal "$unseal_key" >/dev/null || { echo "openbao unseal failed" >&2; exit 1; }

if [ "$first_start" = true ]; then
  BAO_TOKEN="$initial_root" bao secrets enable -path=secret kv-v2 >/dev/null
  BAO_TOKEN="$initial_root" bao token create -id="$DEV_TOKEN" -policy=root -orphan >/dev/null
  echo "openbao initialised: KV v2 at secret/, root token id '$DEV_TOKEN'"
fi
echo "openbao unsealed and ready"

wait "$server"
