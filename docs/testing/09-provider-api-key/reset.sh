#!/usr/bin/env bash
# Reloads the stubs and empties the request journal, so a scenario starts without the last one's requests.
exec "$(dirname "$0")/load-stubs.sh"
