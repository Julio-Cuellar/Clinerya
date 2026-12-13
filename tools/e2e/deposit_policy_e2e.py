#!/usr/bin/env python3
"""Comprueba por API los ajustes de anticipo de una clínica en un stack local."""
from __future__ import annotations
import json, os, urllib.error, urllib.request

BASE = os.environ.get("E2E_BASE_URL", "http://localhost:18082")
EMAIL = os.environ.get("E2E_LOGIN_EMAIL", "demo@medicloud.local")
PASSWORD = os.environ.get("E2E_LOGIN_PASSWORD", "Demo12345!")
passed = failed = 0

def call(method: str, path: str, token: str, data=None):
    headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
    body = json.dumps(data).encode() if data is not None else None
    request = urllib.request.Request(BASE + path, data=body, method=method, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            return response.status, response.read().decode()
    except urllib.error.HTTPError as error:
        with error: return error.code, error.read().decode()

def check(name, condition):
    global passed, failed
    if condition: passed += 1; print(f"PASS {name}")
    else: failed += 1; print(f"FAIL {name}")

def main():
    status, raw = call("POST", "/api/v1/auth/login", "", {"email": EMAIL, "password": PASSWORD})
    if status != 200:
        print("FAIL iniciar sesión de prueba")
        return 1
    session = json.loads(raw)
    token, user = session["token"], session["user"]["id"]
    req = urllib.request.Request(BASE + "/api/v1/clinics", headers={"Authorization": f"Bearer {token}"})
    with urllib.request.urlopen(req, timeout=20) as response: clinics = json.loads(response.read())
    clinic = next(c["id"] for c in clinics if c.get("ownerUserId") == user)
    path = f"/api/v1/clinics/{clinic}/payments/settings/deposit-policy"
    status, raw = call("GET", path, token); current = json.loads(raw) if status == 200 else {}
    required = {"enabled", "mode", "fixedAmountCents", "percentBasisPoints", "qrTtlSeconds", "maxFixedAmountCents", "minQrTtlSeconds", "maxQrTtlSeconds"}
    check("GET devuelve política y límites", status == 200 and required <= current.keys())
    invalid = {"enabled": False, "mode": "FIXED", "fixedAmountCents": 0, "percentBasisPoints": None, "qrTtlSeconds": 900}
    check("PUT rechaza monto fijo inválido", call("PUT", path, token, invalid)[0] == 400)
    pey_path = f"/api/v1/clinics/{clinic}/payments/pey/settings"
    pey_status, pey_raw = call("GET", pey_path, token)
    pey = json.loads(pey_raw) if pey_status == 200 else {}
    if pey.get("active") and pey.get("cashBankAccountId"):
        call("PUT", pey_path + "/account", token, {"cashBankAccountId": pey["cashBankAccountId"],
             "peyAccountRef": pey.get("peyAccountRef"), "active": False})
    no_account = {"enabled": True, "mode": "FIXED", "fixedAmountCents": 15050, "percentBasisPoints": None, "qrTtlSeconds": 900}
    no_account_status, no_account_body = call("PUT", path, token, no_account)
    check("PUT rechaza anticipo activo sin cuenta CoDi", no_account_status == 400 and "Primero guarda" in no_account_body)
    if pey.get("active") and pey.get("cashBankAccountId"):
        call("PUT", pey_path + "/account", token, {"cashBankAccountId": pey["cashBankAccountId"],
             "peyAccountRef": pey.get("peyAccountRef"), "active": True})
    valid = {"enabled": False, "mode": "PERCENT", "fixedAmountCents": None, "percentBasisPoints": 1250, "qrTtlSeconds": 900}
    status, _ = call("PUT", path, token, valid)
    check("PUT guarda una política válida desactivada", status == 200)
    status, raw = call("GET", path, token); saved = json.loads(raw) if status == 200 else {}
    check("GET refleja el último guardado", saved.get("mode") == "PERCENT" and saved.get("percentBasisPoints") == 1250)
    other = "00000000-0000-4000-8000-000000000000"
    other_status, _ = call("GET", f"/api/v1/clinics/{other}/payments/settings/deposit-policy", token)
    write_status, _ = call("PUT", f"/api/v1/clinics/{other}/payments/settings/deposit-policy", token, valid)
    check("otra clínica no puede leer ni escribir", other_status in (403, 404) and write_status in (403, 404))
    if current and required <= current.keys():
        original = {key: current[key] for key in ("enabled", "mode", "fixedAmountCents", "percentBasisPoints", "qrTtlSeconds")}
        call("PUT", path, token, original)
    print(f"RESULTADO: {passed} PASS, {failed} FAIL")
    return 1 if failed else 0

if __name__ == "__main__": raise SystemExit(main())
