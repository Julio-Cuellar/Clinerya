#!/usr/bin/env python3
"""Envía un webhook Standard Webhooks al backend local con credenciales de prueba."""
import argparse
import base64
import hmac
import pathlib
import re
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("url", help="URL local del webhook, con o sin clave")
    parser.add_argument("body", help="cuerpo JSON")
    parser.add_argument("webhook_id", nargs="?")
    parser.add_argument("--secret", help="secreto whsec_ de prueba; por defecto lee test-webhook-secret.txt")
    parser.add_argument("--webhook-key", help="clave URL-safe que se agrega a la URL")
    args = parser.parse_args()

    url = urllib.parse.urlsplit(args.url)
    if url.scheme != "http" or url.hostname not in {"localhost", "127.0.0.1", "::1"}:
        parser.error("usa una URL HTTP local")
    if args.webhook_key:
        if not re.fullmatch(r"[A-Za-z0-9_-]{43}", args.webhook_key):
            parser.error("clave de URL inválida")
        url = url._replace(path=url.path.rstrip("/") + "/" + args.webhook_key)

    secret = args.secret or pathlib.Path(__file__).with_name("test-webhook-secret.txt").read_text().strip()
    try:
        if not secret.startswith("whsec_"):
            raise ValueError
        key = base64.b64decode(secret.removeprefix("whsec_"), validate=True)
        if not key:
            raise ValueError
    except ValueError:
        parser.error("secreto de prueba inválido")

    body = args.body.encode()
    wid = args.webhook_id or "msg_e2e_" + uuid.uuid4().hex[:12]
    stamp = str(int(time.time()))
    signature = base64.b64encode(hmac.digest(key, f"{wid}.{stamp}.".encode() + body, "sha256")).decode()
    request = urllib.request.Request(url.geturl(), data=body, headers={
        "Content-Type": "application/json", "webhook-id": wid,
        "webhook-timestamp": stamp, "webhook-signature": "v1," + signature,
    })
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    try:
        with opener.open(request, timeout=10) as response:
            print(response.status)
            return 0
    except urllib.error.HTTPError as error:
        with error:
            print(error.code)
        return 1
    except urllib.error.URLError:
        print("No se pudo contactar el backend local")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
