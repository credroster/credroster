#!/usr/bin/env python3
"""Sets up a Keycloak realm for Credroster: realm, client, groups claim, admin group, and optionally a first admin.

Run it with `mise run keycloak-setup`. It only adds what is missing and never removes anything, so it is safe to run
again and against an existing realm. At the end it writes the issuer, client id and client secret to .env.local.

Settings (environment variables, all optional):

  KEYCLOAK_URL                  Keycloak as the browser reaches it        http://localhost:8180
  KEYCLOAK_ADMIN                Keycloak admin user (master realm)        admin
  KEYCLOAK_ADMIN_PASSWORD       its password                              admin
  CREDROSTER_REALM               realm to set up; asked for when not set (suggests credroster)
  OAUTH_CLIENT_ID               client id for Credroster                   credroster
  CREDROSTER_URL                 Credroster as the browser reaches it       http://localhost:9091
  CREDROSTER_ADMIN_GROUPS        admin group (the first one is created)    credroster-admins
  CREDROSTER_SETUP_ADMIN_EMAIL   create this user and put it in the admin group
  CREDROSTER_SETUP_ADMIN_PASSWORD   its password (generated and printed when not set)
  CREDROSTER_ENV_FILE            where to write the results                .env.local in the repository
"""

import json
import os
import secrets
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]


def env(name, default=""):
    value = os.environ.get(name, "").strip()
    return value if value else default


KEYCLOAK = env("KEYCLOAK_URL", "http://localhost:8180").rstrip("/")
REALM = env("CREDROSTER_REALM")
DEFAULT_REALM = "credroster"
CLIENT_ID = env("OAUTH_CLIENT_ID", "credroster")
CREDROSTER = env("CREDROSTER_URL", "http://localhost:9091").rstrip("/")
GROUP = env("CREDROSTER_ADMIN_GROUPS", "credroster-admins").split(",")[0].strip()
ADMIN_EMAIL = env("CREDROSTER_SETUP_ADMIN_EMAIL").lower()
ENV_FILE = Path(env("CREDROSTER_ENV_FILE", str(REPO / ".env.local")))

# Must match the client name in Credroster's configuration (micronaut.security.oauth2.clients.oidc).
CALLBACK = f"{CREDROSTER}/oauth/callback/oidc"


class Keycloak:
    def __init__(self, base, user, password):
        self.base = base
        self.token = self._login(user, password)

    def _login(self, user, password):
        data = urllib.parse.urlencode({"client_id": "admin-cli", "grant_type": "password", "username": user,
                                       "password": password}).encode()
        try:
            with urllib.request.urlopen(f"{self.base}/realms/master/protocol/openid-connect/token", data) as r:
                return json.load(r)["access_token"]
        except urllib.error.HTTPError as e:
            sys.exit(f"Could not sign in to Keycloak at {self.base} as {user}: HTTP {e.code}. "
                     "Check KEYCLOAK_ADMIN and KEYCLOAK_ADMIN_PASSWORD.")
        except urllib.error.URLError as e:
            sys.exit(f"Could not reach Keycloak at {self.base}: {e.reason}. Is it running? Check KEYCLOAK_URL.")

    def call(self, method, path, body=None, allow_404=False):
        request = urllib.request.Request(f"{self.base}/admin{path}", method=method,
                                         data=None if body is None else json.dumps(body).encode(),
                                         headers={"Authorization": f"Bearer {self.token}",
                                                  "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(request) as r:
                text = r.read().decode()
                return json.loads(text) if text else None
        except urllib.error.HTTPError as e:
            if allow_404 and e.code == 404:
                return None
            sys.exit(f"Keycloak refused {method} {path}: HTTP {e.code} {e.read().decode()[:300]}")


def step(message):
    print(f"  {message}")


def choose_realm(kc):
    """CREDROSTER_REALM when set; otherwise ask, listing the realms that exist. Without a terminal there is no one to
    ask, so it stops rather than guess which realm to change."""
    if REALM:
        return REALM
    realms = [r["realm"] for r in kc.call("GET", "/realms") or [] if r["realm"] != "master"]
    default = env("OAUTH_ISSUER").rstrip("/").rsplit("/realms/", 1)[-1] if "/realms/" in env("OAUTH_ISSUER") \
        else DEFAULT_REALM
    if not sys.stdin.isatty():
        sys.exit("Set CREDROSTER_REALM to the realm to set up (no terminal to ask on). Existing realms: "
                 + (", ".join(realms) if realms else "none besides master"))
    print(f"  existing realms: {', '.join(realms) if realms else 'none besides master'}")
    while True:
        answer = input(f"  Keycloak realm to set up [{default}]: ").strip() or default
        if answer == "master":
            print("  Use a realm of its own for Credroster, not master.")
            continue
        if answer not in realms:
            confirm = input(f"  Realm {answer} does not exist. Create it? [Y/n]: ").strip().lower()
            if confirm not in ("", "y", "yes"):
                continue
        return answer


def ensure_realm(kc):
    if kc.call("GET", f"/realms/{REALM}", allow_404=True) is not None:
        step(f"realm {REALM}: exists")
        return
    kc.call("POST", "/realms", {"realm": REALM, "enabled": True})
    step(f"realm {REALM}: created")


def ensure_client(kc):
    wanted_redirect = CALLBACK
    wanted_logout = f"{CREDROSTER}/*"
    found = kc.call("GET", f"/realms/{REALM}/clients?clientId={urllib.parse.quote(CLIENT_ID)}")
    if not found:
        kc.call("POST", f"/realms/{REALM}/clients", {
            "clientId": CLIENT_ID,
            "name": "Credroster",
            "protocol": "openid-connect",
            "enabled": True,
            "publicClient": False,
            "standardFlowEnabled": True,
            "directAccessGrantsEnabled": False,
            "implicitFlowEnabled": False,
            "serviceAccountsEnabled": False,
            "rootUrl": CREDROSTER,
            "redirectUris": [wanted_redirect],
            "webOrigins": [CREDROSTER],
            "attributes": {"post.logout.redirect.uris": wanted_logout},
        })
        step(f"client {CLIENT_ID}: created")
        return kc.call("GET", f"/realms/{REALM}/clients?clientId={urllib.parse.quote(CLIENT_ID)}")[0]

    client = found[0]
    changes = []
    if client.get("publicClient"):
        client["publicClient"] = False
        changes.append("client authentication on")
    if not client.get("standardFlowEnabled"):
        client["standardFlowEnabled"] = True
        changes.append("standard flow on")
    if wanted_redirect not in client.get("redirectUris", []):
        client["redirectUris"] = client.get("redirectUris", []) + [wanted_redirect]
        changes.append(f"redirect URI {wanted_redirect}")
    if CREDROSTER not in client.get("webOrigins", []) and "+" not in client.get("webOrigins", []):
        client["webOrigins"] = client.get("webOrigins", []) + [CREDROSTER]
        changes.append(f"web origin {CREDROSTER}")
    attributes = client.setdefault("attributes", {})
    logout = [u for u in attributes.get("post.logout.redirect.uris", "").split("##") if u]
    if wanted_logout not in logout and "+" not in logout:
        attributes["post.logout.redirect.uris"] = "##".join(logout + [wanted_logout])
        changes.append(f"post logout redirect URI {wanted_logout}")
    if changes:
        kc.call("PUT", f"/realms/{REALM}/clients/{client['id']}", client)
        step(f"client {CLIENT_ID}: updated ({', '.join(changes)})")
    else:
        step(f"client {CLIENT_ID}: exists")
    return client


def ensure_groups_mapper(kc, client):
    mappers = kc.call("GET", f"/realms/{REALM}/clients/{client['id']}/protocol-mappers/models") or []
    for m in mappers:
        if m.get("protocolMapper") == "oidc-group-membership-mapper" and m.get("config", {}).get("claim.name") == "groups":
            if m["config"].get("id.token.claim") != "true":
                m["config"]["id.token.claim"] = "true"
                kc.call("PUT", f"/realms/{REALM}/clients/{client['id']}/protocol-mappers/models/{m['id']}", m)
                step("groups claim: now added to the ID token")
            else:
                step("groups claim: exists")
            return
    kc.call("POST", f"/realms/{REALM}/clients/{client['id']}/protocol-mappers/models", {
        "name": "groups",
        "protocol": "openid-connect",
        "protocolMapper": "oidc-group-membership-mapper",
        "config": {"claim.name": "groups", "full.path": "true", "id.token.claim": "true",
                   "access.token.claim": "true", "userinfo.token.claim": "true", "multivalued": "true"},
    })
    step("groups claim: added to the ID token")


def ensure_group(kc):
    groups = kc.call("GET", f"/realms/{REALM}/groups?search={urllib.parse.quote(GROUP)}&exact=true") or []
    for g in groups:
        if g["name"] == GROUP:
            step(f"group {GROUP}: exists")
            return g["id"]
    kc.call("POST", f"/realms/{REALM}/groups", {"name": GROUP})
    step(f"group {GROUP}: created")
    return next(g["id"] for g in kc.call("GET", f"/realms/{REALM}/groups?search={urllib.parse.quote(GROUP)}&exact=true")
                if g["name"] == GROUP)


def ensure_admin_user(kc, group_id):
    if not ADMIN_EMAIL:
        return
    users = kc.call("GET", f"/realms/{REALM}/users?email={urllib.parse.quote(ADMIN_EMAIL)}&exact=true") or []
    if users:
        user = users[0]
        step(f"user {ADMIN_EMAIL}: exists (password left as it is)")
    else:
        password = env("CREDROSTER_SETUP_ADMIN_PASSWORD") or secrets.token_urlsafe(12)
        kc.call("POST", f"/realms/{REALM}/users", {
            "username": ADMIN_EMAIL, "email": ADMIN_EMAIL, "emailVerified": True, "enabled": True,
            "credentials": [{"type": "password", "value": password, "temporary": False}],
        })
        user = kc.call("GET", f"/realms/{REALM}/users?email={urllib.parse.quote(ADMIN_EMAIL)}&exact=true")[0]
        shown = "the one in CREDROSTER_SETUP_ADMIN_PASSWORD" if env("CREDROSTER_SETUP_ADMIN_PASSWORD") else password
        step(f"user {ADMIN_EMAIL}: created, password {shown}")
    member_of = kc.call("GET", f"/realms/{REALM}/users/{user['id']}/groups") or []
    if any(g["id"] == group_id for g in member_of):
        step(f"user {ADMIN_EMAIL}: already in {GROUP}")
    else:
        kc.call("PUT", f"/realms/{REALM}/users/{user['id']}/groups/{group_id}")
        step(f"user {ADMIN_EMAIL}: added to {GROUP}")


def write_env(values):
    """Sets these keys in the env file, keeping every other line as it is."""
    lines = ENV_FILE.read_text().splitlines() if ENV_FILE.exists() else []
    done = set()
    out = []
    for line in lines:
        key = line.split("=", 1)[0].strip() if "=" in line and not line.lstrip().startswith("#") else None
        if key in values:
            out.append(f"{key}={values[key]}")
            done.add(key)
        else:
            out.append(line)
    for key, value in values.items():
        if key not in done:
            out.append(f"{key}={value}")
    ENV_FILE.write_text("\n".join(out) + "\n")
    ENV_FILE.chmod(0o600)


def existing_env(key):
    if not ENV_FILE.exists():
        return ""
    for line in ENV_FILE.read_text().splitlines():
        if line.startswith(f"{key}="):
            return line.split("=", 1)[1].strip()
    return ""


def main():
    global REALM
    print(f"Setting up Keycloak at {KEYCLOAK} for Credroster at {CREDROSTER}")
    kc = Keycloak(KEYCLOAK, env("KEYCLOAK_ADMIN", "admin"), env("KEYCLOAK_ADMIN_PASSWORD", "admin"))
    REALM = choose_realm(kc)
    print(f"Realm {REALM}:")
    ensure_realm(kc)
    client = ensure_client(kc)
    ensure_groups_mapper(kc, client)
    group_id = ensure_group(kc)
    ensure_admin_user(kc, group_id)

    secret = kc.call("GET", f"/realms/{REALM}/clients/{client['id']}/client-secret")["value"]
    values = {
        "OAUTH_ISSUER": f"{KEYCLOAK}/realms/{REALM}",
        "OAUTH_CLIENT_ID": CLIENT_ID,
        "OAUTH_CLIENT_SECRET": secret,
    }
    write_env(values)
    step(f"wrote OAUTH_ISSUER, OAUTH_CLIENT_ID and OAUTH_CLIENT_SECRET to {ENV_FILE}")
    print(f"Done. Restart Credroster and sign in at {CREDROSTER}/")


if __name__ == "__main__":
    main()
