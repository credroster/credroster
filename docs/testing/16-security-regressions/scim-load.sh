#!/usr/bin/env bash
# Creates N people through SCIM, then times a lookup by email, by id and a page, so you can see that a request does not
# get slower as the number of people grows.
#   SCIM_TOKEN=scim_... ./scim-load.sh [N]      (default 300; CREDROSTER defaults to http://localhost:9091)
set -euo pipefail
CREDROSTER="${CREDROSTER:-http://localhost:9091}"
: "${SCIM_TOKEN:?set SCIM_TOKEN}"
N="${1:-300}"
BASE="$CREDROSTER/scim/v2"
RUN="load$RANDOM"
H=(-H "Authorization: Bearer $SCIM_TOKEN" -H 'Accept: application/scim+json')

ms() { curl -s -o /dev/null -w '%{time_total}' "${H[@]}" "$@" | awk '{printf "%.0f ms", $1 * 1000}'; }

echo "creating $N people ..."
first=""
for i in $(seq 1 "$N"); do
  id=$(curl -s -X POST "$BASE/Users" "${H[@]}" -H 'Content-Type: application/scim+json' \
    -d "{\"userName\":\"$RUN-$i@example.com\",\"name\":{\"formatted\":\"Load $i\"},\"active\":true}" | jq -r .id)
  [ -n "$first" ] || first="$id"
  last="$id"
  if [ $((i % 100)) -eq 0 ]; then echo "  $i created"; fi
done

echo "lookup by email (first person):  $(ms "$BASE/Users?filter=userName%20eq%20%22$RUN-1@example.com%22")"
echo "lookup by email (last person):   $(ms "$BASE/Users?filter=userName%20eq%20%22$RUN-$N@example.com%22")"
echo "get by id (first person):        $(ms "$BASE/Users/$first")"
echo "get by id (last person):         $(ms "$BASE/Users/$last")"
echo "create one more (uniqueness):    $(curl -s -o /dev/null -w '%{time_total}' -X POST "$BASE/Users" "${H[@]}" -H 'Content-Type: application/scim+json' -d "{\"userName\":\"$RUN-extra@example.com\"}" | awk '{printf "%.0f ms", $1 * 1000}')"
echo "page of 100:                     $(ms "$BASE/Users?startIndex=1&count=100")"
echo "Expect each single-person request to take about the same however many people there are (tens of ms)."
