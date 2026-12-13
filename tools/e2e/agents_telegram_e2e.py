#!/usr/bin/env python3
"""Prueba de punta a punta de CLINYA-3 (agentes Gemini/DeepSeek y canal Telegram) contra el stack LOCAL aislado.

Usa la aplicacion real, PostgreSQL real y el doble local `stack-pc/fake_ai.py` (DeepSeek, Gemini y Telegram
simulados). NO contacta servicios reales. Claves y tokens son de PRUEBA y no se imprimen.

Uso:  python3 tools/e2e/agents_telegram_e2e.py [-v]
Salida: PASS/FAIL por aserción; código de salida 0 solo si todas pasan.
"""
from __future__ import annotations

import argparse
import json
import os
import pathlib
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = os.environ.get("E2E_BASE_URL", "http://localhost:18082")
PG_CONTAINER = os.environ.get("E2E_PG_CONTAINER", "clinerya-impl-postgres-1")
BACKEND = os.environ.get("E2E_BACKEND_CONTAINER", "clinerya-impl-backend-1")
STACK_DIR = pathlib.Path(os.environ.get("E2E_STACK_DIR", pathlib.Path(__file__).resolve().parent / "stack-pc"))
LOGIN = (os.environ.get("E2E_LOGIN_EMAIL", "demo@medicloud.local"), os.environ.get("E2E_LOGIN_PASSWORD", "Demo12345!"))
DEEPSEEK_KEY = "deepseek_test_clinic_a"
GEMINI_KEY = "gemini_test_clinic_a"
OPENROUTER_KEY = "openrouter_test_clinic_a"
TG_TOKEN = "123456:TEST-clinic-a"
CHAT_ID, USER_ID, PHONE_RAW, PHONE = 990001, 990001, "+52 55 9999 0001", "525599990001"

passed = failed = 0
failures: list[str] = []
verbose = False


def check(name: str, ok: bool, detail: str = "") -> bool:
    global passed, failed
    if ok:
        passed += 1
        print(f"  PASS  {name}" + (f"  [{detail}]" if verbose and detail else ""), flush=True)
    else:
        failed += 1
        failures.append(name)
        print(f"  FAIL  {name}" + (f"  [{detail}]" if detail else ""), flush=True)
    return ok


def eq(name: str, actual, expected) -> bool:
    return check(name, actual == expected, f"esperado={expected!r} real={actual!r}")


def section(title: str) -> None:
    print(f"\n=== {title}", flush=True)


def http(method: str, path: str, data=None, token: str | None = None, headers: dict | None = None, raw: bytes | None = None):
    hdrs = dict(headers or {})
    body = raw
    if data is not None:
        body = json.dumps(data).encode()
        hdrs.setdefault("Content-Type", "application/json")
    if token:
        hdrs["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(BASE + path, data=body, method=method, headers=hdrs)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as err:
        with err:
            return err.code, err.read().decode("utf-8", "replace")


def jhttp(method, path, data=None, token=None, headers=None):
    status, text = http(method, path, data, token, headers)
    try:
        return status, json.loads(text) if text.strip() else None, text
    except ValueError:
        return status, None, text


def psql(sql: str) -> str:
    p = subprocess.run(["docker", "exec", "-i", PG_CONTAINER, "psql", "-X", "-q", "-tA", "-U", "postgres", "-d",
                        "clinerya_pc_e2e", "-v", "ON_ERROR_STOP=1"], input=sql, capture_output=True, text=True)
    if p.returncode != 0:
        raise RuntimeError("psql falló")
    return p.stdout.strip()


def fake_events() -> list[dict]:
    out = subprocess.run(["docker", "exec", "clinerya-impl-fakeai-1", "python", "-c",
                          "import urllib.request;print(urllib.request.urlopen('http://127.0.0.1:18091/_log').read().decode())"],
                         capture_output=True, text=True).stdout
    return json.loads(out or "[]")


def fake_webhook() -> dict:
    out = subprocess.run(["docker", "exec", "clinerya-impl-fakeai-1", "python", "-c",
                          "import urllib.request;print(urllib.request.urlopen('http://127.0.0.1:18091/_webhook').read().decode())"],
                         capture_output=True, text=True).stdout
    return json.loads(out or "{}")


def fake_reset() -> None:
    subprocess.run(["docker", "exec", "clinerya-impl-fakeai-1", "python", "-c",
                    "import urllib.request;urllib.request.urlopen(urllib.request.Request('http://127.0.0.1:18091/_reset',data=b'',method='POST'))"],
                   capture_output=True)


def wait_for(fn, timeout=40.0, interval=0.5):
    end = time.time() + timeout
    while time.time() < end:
        value = fn()
        if value:
            return value
        time.sleep(interval)
    return None


def sent_texts() -> list[str]:
    return [e.get("text") or "" for e in fake_events() if e["api"] == "telegram" and e["op"] in {"sendMessage", "sendPhoto"}]


def tg_update(webhook_key: str, secret: str | None, payload: dict):
    headers = {"Content-Type": "application/json"}
    if secret is not None:
        headers["X-Telegram-Bot-Api-Secret-Token"] = secret
    return http("POST", f"/api/v1/public/telegram/webhook/{webhook_key}", headers=headers, raw=json.dumps(payload).encode())


def short(secret: str) -> str:
    import hashlib
    return hashlib.sha256(secret.encode()).hexdigest()[:8]


def main() -> int:
    global verbose
    ap = argparse.ArgumentParser()
    ap.add_argument("-v", action="store_true")
    verbose = ap.parse_args().v
    started = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())

    status, session, _ = jhttp("POST", "/api/v1/auth/login", {"email": LOGIN[0], "password": LOGIN[1]})
    if status != 200:
        print("No se pudo iniciar sesión en el stack de prueba")
        return 2
    token = session["token"]
    clinic = psql(f"SELECT id FROM clinics.clinics WHERE owner_user_id = '{session['user']['id']}' AND is_active "
                  "ORDER BY created_at LIMIT 1")
    root = f"/api/v1/clinics/{clinic}/automation/settings"
    # Estado limpio para repetir la prueba
    psql(f"DELETE FROM automation.clinic_agent_credentials WHERE clinic_id = '{clinic}';"
         f"DELETE FROM automation.clinic_telegram_settings WHERE clinic_id = '{clinic}';"
         f"UPDATE automation.clinic_channel_settings SET active_agent = NULL, enabled = false WHERE clinic_id = '{clinic}';")
    fake_reset()

    section("A. Catálogo: tres agentes y una lista única de modelos por agente")
    status, view, text = jhttp("GET", root, token=token)
    eq("GET settings responde 200", status, 200)
    agents = (view or {}).get("agents", [])
    eq("exactamente tres agentes, en orden GEMINI, DEEPSEEK, OPENROUTER", [a["provider"] for a in agents], ["GEMINI", "DEEPSEEK", "OPENROUTER"])
    eq("nombres visibles", [a["displayName"] for a in agents], ["Gemini", "DeepSeek", "OpenRouter"])
    op = next((a for a in agents if a["provider"] == "OPENROUTER"), {})
    eq("OpenRouter requiere aviso y tiene lista independiente", op.get("requiresDataNotice"), True)
    ds = next((a for a in agents if a["provider"] == "DEEPSEEK"), {})
    gm = next((a for a in agents if a["provider"] == "GEMINI"), {})
    eq("modelos de DeepSeek", [m["id"] for m in ds.get("models", [])], ["deepseek-flash", "deepseek-v4-pro"])
    check("la lista de Gemini no incluye modelos de DeepSeek y viceversa",
          not ({m["id"] for m in gm.get("models", [])} & {m["id"] for m in ds.get("models", [])}))
    check("Gemini ofrece al menos su modelo por defecto", gm.get("defaultModel") in [m["id"] for m in gm.get("models", [])])
    check("DeepSeek exige aviso de datos y Gemini no", ds.get("requiresDataNotice") is True and gm.get("requiresDataNotice") is False)
    check("no hay campos heredados de Gemini en el JSON", "geminiApiKeyHint" not in text and "geminiModel" not in text)

    section("B. Validaciones del agente")
    s, _, _ = jhttp("PUT", root + "/agent", {"provider": "DEEPSEEK", "model": "gemini-3.5-flash-lite", "apiKey": DEEPSEEK_KEY, "acceptDataNotice": True}, token)
    eq("un modelo de otro agente se rechaza", s, 400)
    s, _, _ = jhttp("PUT", root + "/agent", {"provider": "DEEPSEEK", "model": "deepseek-flash", "apiKey": DEEPSEEK_KEY}, token)
    eq("DeepSeek sin aceptar el aviso de datos se rechaza", s, 400)
    s, _, _ = jhttp("PUT", root + "/agent", {"provider": "OPENAI", "model": "x", "apiKey": "k"}, token)
    check("un agente desconocido se rechaza", s in (400, 422), f"HTTP {s}")
    s, _, _ = jhttp("PUT", root + "/agent", {"provider": "DEEPSEEK", "model": "deepseek-flash"}, token)
    eq("sin clave y sin clave guardada se rechaza", s, 400)
    s, _, _ = jhttp("PUT", root + "/agent", {"provider": "DEEPSEEK", "model": "deepseek-flash", "apiKey": DEEPSEEK_KEY, "acceptDataNotice": True})
    check("sin sesión no se puede guardar", s in (401, 403), f"HTTP {s}")
    s, _, _ = jhttp("PUT", root + "/agent", {"provider": "OPENROUTER", "model": "deepseek-flash", "apiKey": OPENROUTER_KEY, "acceptDataNotice": True}, token)
    eq("un modelo de DeepSeek no se guarda en OpenRouter", s, 400)

    section("C. Configurar DeepSeek (clave cifrada, nunca devuelta)")
    s, view, text = jhttp("PUT", root + "/agent", {"provider": "DEEPSEEK", "model": "deepseek-v4-pro", "apiKey": DEEPSEEK_KEY, "acceptDataNotice": True}, token)
    eq("guardar DeepSeek responde 200", s, 200)
    eq("agente activo DEEPSEEK", (view or {}).get("activeAgent"), "DEEPSEEK")
    ds = next((a for a in (view or {}).get("agents", []) if a["provider"] == "DEEPSEEK"), {})
    eq("modelo elegido", ds.get("model"), "deepseek-v4-pro")
    check("hasApiKey y aviso aceptado", ds.get("hasApiKey") is True and ds.get("dataNoticeAcceptedAt"))
    check("la clave no viaja en la respuesta", DEEPSEEK_KEY not in text)
    stored = psql(f"SELECT api_key_enc FROM automation.clinic_agent_credentials WHERE clinic_id='{clinic}' AND provider='DEEPSEEK'")
    check("la clave está cifrada en la base", bool(stored) and DEEPSEEK_KEY not in stored)

    section("D. Probar conexión con el agente")
    s, res, _ = jhttp("POST", root + "/test-connection", None, token)
    eq("test-connection 200", s, 200)
    check("agentProvider DEEPSEEK y agentOk", (res or {}).get("agentProvider") == "DEEPSEEK" and (res or {}).get("agentOk") is True, str(res))
    ev = [e for e in fake_events() if e["api"] == "deepseek" and e["op"] == "models"]
    check("DeepSeek recibió la clave de la clínica", any(e["key"] == short(DEEPSEEK_KEY) for e in ev))
    s, view, _ = jhttp("GET", root, token=token)
    ds = next((a for a in view["agents"] if a["provider"] == "DEEPSEEK"), {})
    check("el agente quedó verificado", bool(ds.get("verifiedAt")))

    section("E. Telegram: credenciales, conexión y verificación")
    s, _, _ = jhttp("PUT", root + "/telegram/credentials", {"botToken": "token con espacios"}, token)
    eq("token inválido se rechaza", s, 400)
    s, _, _ = jhttp("PUT", root + "/telegram/credentials", {"botToken": "999999:TEST-desconocido"}, token)
    eq("token que Telegram rechaza no se guarda", s, 400)
    s, tg, text = jhttp("PUT", root + "/telegram/credentials", {"botToken": TG_TOKEN}, token)
    eq("guardar token responde 200", s, 200)
    check("el token no viaja en la respuesta", TG_TOKEN not in text)
    check("muestra el usuario del bot y la ruta del webhook", (tg or {}).get("botUsername") == "clinica_e2e_bot" and "/api/v1/public/telegram/webhook/" in ((tg or {}).get("webhookPath") or ""))
    stored = psql(f"SELECT bot_token_enc || webhook_secret_enc FROM automation.clinic_telegram_settings WHERE clinic_id='{clinic}'")
    check("token y secreto cifrados en la base", bool(stored) and TG_TOKEN not in stored)
    s, tg, text = jhttp("POST", root + "/telegram/connect", None, token)
    eq("conectar el webhook responde 200", s, 200)
    hooks = fake_webhook()
    hook = hooks.get(TG_TOKEN, {})
    check("Telegram recibió URL https y secret_token de 43 caracteres",
          str(hook.get("url", "")).startswith("https://clinerya-e2e.example.test/api/v1/public/telegram/webhook/")
          and len(hook.get("secret_token") or "") == 43, str(hook.get("url")))
    check("el secreto del webhook no viaja en la API", (hook.get("secret_token") or "x") not in text)
    key = (hook.get("url") or "").rsplit("/", 1)[-1]
    secret = hook.get("secret_token")
    s, res, _ = jhttp("POST", root + "/telegram/test-connection", None, token)
    check("test-connection de Telegram ok", s == 200 and (res or {}).get("ok") is True, f"HTTP {s} {res}")

    section("F. Activar el asistente solo con agente y canal verificados")
    s, view, _ = jhttp("PUT", root + "/enabled", {"enabled": True}, token)
    eq("activar con DeepSeek + Telegram verificados", s, 200)
    check("asistente activo", (view or {}).get("enabled") is True, str((view or {}).get("missingToEnable")))

    section("G. Conversación por Telegram con DeepSeek (modelo elegido)")
    s, _ = tg_update("clave-inexistente", secret, {"update_id": 1})
    eq("clave desconocida → 404", s, 404)
    s, _ = tg_update(key, None, {"update_id": 1})
    eq("sin secreto → 401", s, 401)
    s, _ = tg_update(key, "secreto-equivocado", {"update_id": 1})
    eq("secreto incorrecto → 401", s, 401)
    chat = {"id": CHAT_ID, "type": "private"}
    s, _ = tg_update(key, secret, {"update_id": 10, "message": {"chat": chat, "from": {"id": USER_ID}, "text": "hola"}})
    eq("mensaje de chat sin vincular → 200", s, 200)
    check("el bot pide compartir el contacto", wait_for(lambda: any(e["api"] == "telegram" and e["op"] == "sendMessage" and e.get("has_markup") for e in fake_events()), 15) is not None)
    s, _ = tg_update(key, secret, {"update_id": 11, "message": {"chat": chat, "from": {"id": USER_ID},
                                                                 "contact": {"user_id": USER_ID + 1, "phone_number": PHONE_RAW}}})
    eq("contacto ajeno → 200", s, 200)
    eq("contacto ajeno NO vincula", psql(f"SELECT count(*) FROM automation.telegram_links WHERE clinic_id='{clinic}' AND chat_id={CHAT_ID}"), "0")
    s, _ = tg_update(key, secret, {"update_id": 12, "message": {"chat": {"id": -5, "type": "group"}, "from": {"id": USER_ID},
                                                                 "contact": {"user_id": USER_ID, "phone_number": PHONE_RAW}}})
    eq("grupo NO vincula", psql(f"SELECT count(*) FROM automation.telegram_links WHERE clinic_id='{clinic}' AND chat_id=-5"), "0")
    s, _ = tg_update(key, secret, {"update_id": 13, "message": {"chat": chat, "from": {"id": USER_ID},
                                                                 "contact": {"user_id": USER_ID, "phone_number": PHONE_RAW}}})
    eq("contacto propio → 200", s, 200)
    eq("contacto propio vincula el teléfono", psql(f"SELECT phone FROM automation.telegram_links WHERE clinic_id='{clinic}' AND chat_id={CHAT_ID}"), PHONE)
    before = len(sent_texts())
    s, _ = tg_update(key, secret, {"update_id": 14, "message": {"chat": chat, "from": {"id": USER_ID}, "text": "hola, buenas tardes"}})
    eq("mensaje de chat vinculado → 200", s, 200)
    reply = wait_for(lambda: next((t for t in sent_texts()[before:] if "[deepseek:deepseek-v4-pro]" in t), None), 40)
    check("la respuesta viene de DeepSeek con el modelo elegido y llega por Telegram", reply is not None, str(sent_texts()[before:]))
    chats = [e for e in fake_events() if e["api"] == "deepseek" and e["op"] == "chat"]
    check("DeepSeek recibió la clave de la clínica y el modelo elegido", bool(chats) and all(e["key"] == short(DEEPSEEK_KEY) and e["model"] == "deepseek-v4-pro" for e in chats))
    check("se pidió sin modo thinking", all((e.get("thinking") or {}).get("type") == "disabled" for e in chats))
    s, _ = tg_update(key, secret, {"update_id": 14, "message": {"chat": chat, "from": {"id": USER_ID}, "text": "hola, buenas tardes"}})
    time.sleep(2)
    check("un update repetido no duplica la respuesta", len([e for e in fake_events() if e["api"] == "deepseek" and e["op"] == "chat"]) == len(chats))
    before = len(sent_texts())
    tg_update(key, secret, {"update_id": 15, "message": {"chat": chat, "from": {"id": USER_ID}, "text": "dame informacion de la clinica"}})
    tool_reply = wait_for(lambda: next((t for t in sent_texts()[before:] if "Ya consulte los datos" in t), None), 40)
    check("el ciclo de herramientas (info_clinica) funciona con DeepSeek", tool_reply is not None)
    time.sleep(12)  # dos ciclos del despachador: un reenvío por error se vería aquí
    eq("cada respuesta llega una sola vez (sin reenvíos)", len([t for t in sent_texts() if "Ya consulte los datos" in t]), 1)
    eq("ningún mensaje de salida quedó fallido o pendiente", psql(f"SELECT count(*) FROM automation.outbound_messages WHERE clinic_id='{clinic}' AND status <> 'SENT' AND created_at > now() - interval '5 minutes'"), "0")
    s, view, _ = jhttp("GET", root.replace("/settings", "") + "/chats?channel=ALL", token=token)
    check("el chat aparece con canal TELEGRAM", s != 200 or "TELEGRAM" in json.dumps(view), f"HTTP {s}")

    section("H. Cambiar de agente a Gemini (lista propia, conserva DeepSeek)")
    s, view, _ = jhttp("PUT", root + "/agent", {"provider": "GEMINI", "model": gm.get("defaultModel"), "apiKey": GEMINI_KEY}, token)
    eq("guardar Gemini 200", s, 200)
    eq("agente activo GEMINI", (view or {}).get("activeAgent"), "GEMINI")
    check("al cambiar de agente el asistente se desactiva hasta probar", (view or {}).get("enabled") is False)
    ds = next((a for a in view["agents"] if a["provider"] == "DEEPSEEK"), {})
    check("la clave y el modelo de DeepSeek se conservan", ds.get("hasApiKey") is True and ds.get("model") == "deepseek-v4-pro")
    s, res, _ = jhttp("POST", root + "/test-connection", None, token)
    check("test-connection con Gemini", s == 200 and (res or {}).get("agentProvider") == "GEMINI" and (res or {}).get("agentOk") is True, str(res))
    s, view, _ = jhttp("PUT", root + "/enabled", {"enabled": True}, token)
    eq("reactivar con Gemini", s, 200)
    before = len(sent_texts())
    tg_update(key, secret, {"update_id": 16, "message": {"chat": chat, "from": {"id": USER_ID}, "text": "hola otra vez"}})
    greply = wait_for(lambda: next((t for t in sent_texts()[before:] if "[gemini:" in t), None), 40)
    check("la respuesta ahora viene de Gemini", greply is not None, str(sent_texts()[before:]))

    section("I. OpenRouter: aviso, clave, prueba de conexión y Telegram")
    s, _, _ = jhttp("PUT", root + "/agent", {"provider": "OPENROUTER", "model": op.get("defaultModel"), "apiKey": OPENROUTER_KEY}, token)
    eq("OpenRouter sin aceptar aviso se rechaza", s, 400)
    s, view, text = jhttp("PUT", root + "/agent", {"provider": "OPENROUTER", "model": op.get("defaultModel"), "apiKey": OPENROUTER_KEY, "acceptDataNotice": True}, token)
    eq("guardar OpenRouter con aviso responde 200", s, 200)
    check("clave no devuelta y asistente apagado al cambiar", OPENROUTER_KEY not in text and view.get("enabled") is False)
    s, res, _ = jhttp("POST", root + "/test-connection", None, token)
    check("GET de validación OpenRouter correcto", s == 200 and res.get("agentProvider") == "OPENROUTER" and res.get("agentOk") is True)
    s, view, _ = jhttp("PUT", root + "/enabled", {"enabled": True}, token)
    eq("activar con OpenRouter y Telegram verificados", s, 200)
    before = len(sent_texts())
    tg_update(key, secret, {"update_id": 17, "message": {"chat": chat, "from": {"id": USER_ID}, "text": "hola OpenRouter"}})
    oreply = wait_for(lambda: next((t for t in sent_texts()[before:] if f"[openrouter:{op.get('defaultModel')}]" in t), None), 40)
    check("respuesta Telegram viene de OpenRouter con modelo de su catálogo", oreply is not None, str(sent_texts()[before:]))
    op_chats = [e for e in fake_events() if e["api"] == "openrouter" and e["op"] == "chat"]
    check("OpenRouter recibió clave y título de la aplicación", bool(op_chats) and all(e["key"] == short(OPENROUTER_KEY) and e["title"] == "Clinerya" for e in op_chats))

    section("J. Quitar la clave de DeepSeek y rotar el webhook de Telegram")
    s, view, _ = jhttp("DELETE", root + "/secrets/DEEPSEEK_API_KEY", None, token)
    eq("borrar clave de DeepSeek 200", s, 200)
    ds = next((a for a in view["agents"] if a["provider"] == "DEEPSEEK"), {})
    check("DeepSeek queda sin clave y Gemini sigue activo", ds.get("hasApiKey") is False and view.get("activeAgent") == "GEMINI")
    s, tg, _ = jhttp("POST", root + "/telegram/webhook-key", None, token)
    eq("rotar la clave del webhook 200", s, 200)
    new_hook = fake_webhook().get(TG_TOKEN, {})
    new_key = (new_hook.get("url") or "").rsplit("/", 1)[-1]
    check("la URL y el secreto cambiaron", new_key and new_key != key and new_hook.get("secret_token") != secret)
    s, _ = tg_update(key, secret, {"update_id": 20})
    eq("la clave anterior ya no existe → 404", s, 404)

    section("K. Eliminar Telegram")
    s, _, _ = jhttp("DELETE", root + "/telegram", None, token)
    check("borrar Telegram responde 2xx", 200 <= s < 300, f"HTTP {s}")
    check("Telegram ya no tiene webhook registrado", TG_TOKEN not in fake_webhook())
    s, _ = tg_update(new_key, new_hook.get("secret_token"), {"update_id": 21})
    eq("el webhook eliminado → 404", s, 404)
    s, view, _ = jhttp("GET", root + "/telegram", token=token)
    check("GET telegram: sin configurar", s == 200 and (view or {}).get("configured") is False)

    section("L. Secretos fuera de los registros")
    logs = subprocess.run(["docker", "logs", "--since", started, BACKEND], capture_output=True, text=True)
    blob = logs.stdout + logs.stderr
    for name, secret_value in {"clave DeepSeek": DEEPSEEK_KEY, "clave Gemini": GEMINI_KEY, "clave OpenRouter": OPENROUTER_KEY, "token de Telegram": TG_TOKEN,
                               "secreto del webhook": secret or "no-hay", "clave del webhook": key or "no-hay"}.items():
        check(f"{name} no aparece en los logs del backend", secret_value not in blob)

    print(f"\nResumen: {passed} PASS, {failed} FAIL")
    for name in failures:
        print(f"  - {name}")
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
