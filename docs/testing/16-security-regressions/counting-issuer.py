#!/usr/bin/env python3
"""A pretend OIDC issuer that counts how often Credroster asks it for its discovery document and keys.

  ./counting-issuer.py [port]        (default 8765)

Serves /.well-known/openid-configuration and /jwks (an empty key set, so every key id is unknown), and /count, which
answers the number of requests so far. Used with kid-flood.py to check that Credroster does not refetch an issuer's keys
on every request.
"""
import json
import sys
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8765
COUNTS = {"discovery": 0, "jwks": 0}
LOCK = threading.Lock()


class Handler(BaseHTTPRequestHandler):
    def _send(self, body):
        data = json.dumps(body).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        base = f"http://localhost:{PORT}"
        if self.path == "/.well-known/openid-configuration":
            with LOCK:
                COUNTS["discovery"] += 1
            print(f"discovery #{COUNTS['discovery']}", flush=True)
            self._send({"issuer": base, "jwks_uri": f"{base}/jwks"})
        elif self.path == "/jwks":
            with LOCK:
                COUNTS["jwks"] += 1
            print(f"jwks #{COUNTS['jwks']}", flush=True)
            self._send({"keys": []})
        elif self.path == "/count":
            self._send(COUNTS)
        else:
            self.send_error(404)

    def log_message(self, *args):
        pass


print(f"counting issuer on http://localhost:{PORT} (issuer = http://localhost:{PORT})", flush=True)
HTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
