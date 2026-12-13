#!/usr/bin/env bash
# Sends SCIM requests the way Okta and Entra do, and checks each answer.
#   SCIM_TOKEN=scim_... ./scim-smoke.sh            (CREDROSTER defaults to http://localhost:9091)
# Creates one throwaway person (scim-smoke-<random>@example.com) and leaves them deactivated. Exit code 1 if a check fails.
set -uo pipefail
CREDROSTER="${CREDROSTER:-http://localhost:9091}"
: "${SCIM_TOKEN:?set SCIM_TOKEN to the token from Admin -> Settings -> Provisioning (SCIM)}"
BASE="$CREDROSTER/scim/v2"
EMAIL="scim-smoke-$RANDOM@example.com"
fail=0

# req METHOD PATH [JSON]  -> sets STATUS and BODY
req() {
  local method="$1" path="$2" data="${3:-}" out
  if [ -n "$data" ]; then
    out=$(curl -s -w '\n%{http_code}' -X "$method" "$BASE$path" -H "Authorization: Bearer $SCIM_TOKEN" \
      -H 'Content-Type: application/scim+json' -H 'Accept: application/scim+json' -d "$data")
  else
    out=$(curl -s -w '\n%{http_code}' -X "$method" "$BASE$path" -H "Authorization: Bearer $SCIM_TOKEN" \
      -H 'Accept: application/scim+json')
  fi
  STATUS=$(tail -n1 <<<"$out"); BODY=$(sed '$d' <<<"$out")
}
check() { # description expected actual
  if [ "$2" = "$3" ]; then printf 'PASS  %s\n' "$1"; else printf 'FAIL  %s (expected %s, got %s)\n' "$1" "$2" "$3"; fail=1; fi
}
patch() { printf '{"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],"Operations":[%s]}' "$1"; }
user() { printf '{"schemas":["urn:ietf:params:scim:schemas:core:2.0:User"],"userName":"%s","name":{"givenName":"Smoke","familyName":"Test"},"emails":[{"value":"%s","primary":true,"type":"work"}]%s}' "$EMAIL" "$EMAIL" "$1"; }

# no token
status=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/Users" -H 'Accept: application/scim+json')
check "no token is refused" 401 "$status"
status=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/Users" -H 'Authorization: Bearer scim_wrong')
check "a wrong token is refused" 401 "$status"

req GET /ServiceProviderConfig;                       check "ServiceProviderConfig" 200 "$STATUS"
req GET "/Users?filter=userName%20eq%20%22$EMAIL%22"; check "lookup before create: found nobody" 0 "$(jq -r .totalResults <<<"$BODY")"
req GET "/Users?filter=displayName%20eq%20%22x%22";   check "an unsupported filter is a 400" 400 "$STATUS"
check "  ...with scimType invalidFilter" invalidFilter "$(jq -r .scimType <<<"$BODY")"

req POST /Users "$(user ',"active":true')";           check "create a person" 201 "$STATUS"
ID=$(jq -r .id <<<"$BODY")
check "  ...they are active" true "$(jq -r .active <<<"$BODY")"
req POST /Users "$(user '')";                         check "create the same person again is a conflict" 409 "$STATUS"
req GET "/Users?filter=emails.value%20eq%20%22$EMAIL%22"; check "lookup by email finds them" 1 "$(jq -r .totalResults <<<"$BODY")"
req GET "/Users/$ID";                                 check "get by id" 200 "$STATUS"
req GET "/Users/00000000-0000-0000-0000-000000000000"; check "an unknown id is a 404" 404 "$STATUS"

req PATCH "/Users/$ID" "$(patch '{"op":"replace","path":"displayName","value":"Smoke Renamed"}')"
check "rename with PATCH" "Smoke Renamed" "$(jq -r .displayName <<<"$BODY")"
req PUT "/Users/$ID" "$(user ',"displayName":"Smoke Put"')"
check "a PUT without active renames and leaves them active" "Smoke Put/true" "$(jq -r '"\(.displayName)/\(.active)"' <<<"$BODY")"

# Entra deactivates with a string "False" and a path; Okta with a boolean and no path.
req PATCH "/Users/$ID" "$(patch '{"op":"Replace","path":"active","value":"False"}')"
check "Entra-style deactivation (offboards)" false "$(jq -r .active <<<"$BODY")"
req PUT "/Users/$ID" "$(user '')"
check "a PUT without active does NOT reactivate" false "$(jq -r .active <<<"$BODY")"
req PUT "/Users/$ID" "$(user ',"active":"maybe"')"
check "a PUT with an unreadable active is a 400" 400 "$STATUS"
req GET "/Users/$ID";                                  check "  ...and they are still deactivated" false "$(jq -r .active <<<"$BODY")"
req PATCH "/Users/$ID" "$(patch '{"op":"replace","value":{"active":true}}')"
check "Okta-style reactivation" true "$(jq -r .active <<<"$BODY")"
req PATCH "/Users/$ID" "$(patch '{"op":"replace","value":{"active":false}}')"
check "Okta-style deactivation" false "$(jq -r .active <<<"$BODY")"

req DELETE "/Users/$ID";                              check "DELETE offboards (204)" 204 "$STATUS"
req GET "/Users/$ID";                                 check "  ...they remain, deactivated" false "$(jq -r .active <<<"$BODY")"

echo
echo "Person used: $EMAIL (id $ID). Look at Admin -> Users, their Report, and Admin -> Audit."
exit $fail
