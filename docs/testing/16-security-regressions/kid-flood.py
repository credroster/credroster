#!/usr/bin/env python3
"""Sends many workload reads with made-up key ids to Credroster, then asks the counting issuer how often it was asked.

  CREDROSTER=http://localhost:9091 ./kid-flood.py [requests] [issuer-port]      (defaults: 60, 8765)

The tokens are not signed (the signature is random): they only need an issuer a trust policy names and a future expiry,
which is all an anonymous caller needs to reach the key lookup. Every request is expected to be refused (401 or 403).
"""
import base64
import json
import os
import secrets
import sys
import time
import urllib.error
import urllib.request

CREDROSTER = os.environ.get("CREDROSTER", "http://localhost:9091").rstrip("/")
N = int(sys.argv[1]) if len(sys.argv) > 1 else 60
PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 8765
ISSUER = f"http://localhost:{PORT}"
AUDIENCE = os.environ.get("AUDIENCE", CREDROSTER)


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def fake_token(kid):
    header = b64(json.dumps({"alg": "RS256", "kid": kid}).encode())
    claims = b64(json.dumps({"iss": ISSUER, "aud": AUDIENCE, "exp": int(time.time()) + 300,
                             "team": "payments"}).encode())
    return f"{header}.{claims}.{b64(secrets.token_bytes(64))}"


def exchange(token):
    # A workload sends its platform's token as the bearer on the call that reads a credential.
    request = urllib.request.Request(f"{CREDROSTER}/api/v1/credentials", headers={"Authorization": f"Bearer {token}"})
    try:
        with urllib.request.urlopen(request) as response:
            return response.status
    except urllib.error.HTTPError as e:
        return e.code


def counts():
    with urllib.request.urlopen(f"{ISSUER}/count") as response:
        return json.load(response)


before = counts()
statuses = {}
started = time.time()
for i in range(N):
    status = exchange(fake_token(f"unknown-{i}-{secrets.token_hex(4)}"))
    statuses[status] = statuses.get(status, 0) + 1
after = counts()
print(f"{N} requests in {time.time() - started:.1f}s, answers: {statuses}")
print(f"the issuer was asked for discovery {after['discovery'] - before['discovery']} time(s) and keys "
      f"{after['jwks'] - before['jwks']} time(s)")
ok = (after["discovery"] - before["discovery"]) <= 2 and (after["jwks"] - before["jwks"]) <= 2
print("PASS: fetches are throttled" if ok else f"FAIL: expected at most 2 fetches each, not about {N}")
sys.exit(0 if ok else 1)
