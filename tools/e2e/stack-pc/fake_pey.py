#!/usr/bin/env python3
"""Doble local de Pey para QR, push y consultas de transacciones."""
import itertools
import json
import os
import re
import sys
import time
from decimal import Decimal
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

PNG_B64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=="
QR_LOOKUP = "/transaction/codi/qr/"
POST_PATHS = {"/codi/qr", "/codi/pn"}
INTENT_ID = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
KEYS = {key.strip() for key in os.environ.get("FAKE_PEY_KEYS", "").split(",") if key.strip()}
QR_OWNERS = {}
SEQ = itertools.count(time.time_ns() // 1_000)


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_args):
        pass

    def send_json(self, status, body):
        raw = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def authorized_key(self):
        scheme, _, key = self.headers.get("Authorization", "").partition(" ")
        if scheme == "Bearer" and key in KEYS:
            return key
        self.send_json(401, {"error": "unauthorized"})
        return None

    def do_POST(self):
        path = urlsplit(self.path).path
        log_path = path if path in POST_PATHS else "/unknown"
        key = self.authorized_key()
        if key is None:
            LOG.write(f"POST {log_path} amount=None exp=None meta=None key=-\n")
            return
        amount, expiration, intent_id = None, None, None
        try:
            size = int(self.headers.get("Content-Length", 0))
            body = json.loads(self.rfile.read(size) or b"{}", parse_float=Decimal)
            amount = body.get("amount")
            expiration = body.get("expiration")
            candidate = (body.get("metadata") or {}).get("intentId")
            if isinstance(candidate, str) and INTENT_ID.fullmatch(candidate):
                intent_id = candidate
        except (AttributeError, ValueError):
            self.send_json(400, {"error": "bad request"})
            return
        finally:
            hint = key[-4:] if len(key) > 4 else "-"
            safe_amount = amount if type(amount) is int else None
            if isinstance(amount, Decimal):
                safe_amount = format(amount.normalize(), "f")
            safe_expiration = expiration if type(expiration) is int else None
            LOG.write(f"POST {log_path} amount={safe_amount} exp={safe_expiration} meta={intent_id} key={hint}\n")

        seq = next(SEQ)
        if path == "/codi/qr":
            charge_id = f"FAKEQR{seq}"
            QR_OWNERS[charge_id] = key
            out = {"id": charge_id, "qrString": f"00020101FAKE-CODI-QR-{seq}-AMOUNT-{safe_amount}"}
            if body.get("generateImage") is True:
                out["qrImage"] = PNG_B64
            self.send_json(201, out)
        elif path == "/codi/pn":
            self.send_json(200, {"codiId": f"{seq:020d}", "transactionId": f"01FAKETX{seq:018d}"})
        else:
            self.send_json(404, {"error": "not found"})

    def do_GET(self):
        path = urlsplit(self.path).path
        charge_id = path.removeprefix(QR_LOOKUP)
        if path.startswith(QR_LOOKUP) and re.fullmatch(r"FAKEQR[0-9]+", charge_id):
            LOG.write(f"GET {QR_LOOKUP}{charge_id}\n")
        else:
            LOG.write("GET /transaction/<id>\n" if path.startswith("/transaction/") else "GET /unknown\n")
        key = self.authorized_key()
        if key is None:
            return
        if path.startswith(QR_LOOKUP) and QR_OWNERS.get(charge_id) == key:
            self.send_json(200, {"items": []})
        else:
            self.send_json(404, {"error": "not found"})


if __name__ == "__main__":
    with open(sys.argv[1] if len(sys.argv) > 1 else "fake_pey.log", "a", buffering=1) as LOG:
        with ThreadingHTTPServer(("127.0.0.1", 18090), Handler) as server:
            server.serve_forever()
