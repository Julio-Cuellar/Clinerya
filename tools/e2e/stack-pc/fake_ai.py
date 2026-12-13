#!/usr/bin/env python3
"""Dobles locales de DeepSeek, Gemini y Telegram para la prueba de punta a punta de CLINYA-3.

Nunca contacta servicios reales. Registra cada llamada en el archivo de log (JSON por linea) SIN claves ni tokens
completos: solo un hash corto, para poder comprobar que el sistema envia la clave correcta de cada clinica.
Rutas auxiliares de control (solo pruebas): GET /_log, GET /_webhook (ultimo setWebhook), POST /_reset.
"""
import hashlib
import json
import os
import re
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DEEPSEEK_KEYS = {k for k in os.environ.get("FAKE_DEEPSEEK_KEYS", "").split(",") if k}
GEMINI_KEYS = {k for k in os.environ.get("FAKE_GEMINI_KEYS", "").split(",") if k}
OPENROUTER_KEYS = {k for k in os.environ.get("FAKE_OPENROUTER_KEYS", "").split(",") if k}
TG_TOKENS = {k for k in os.environ.get("FAKE_TELEGRAM_TOKENS", "").split(",") if k}
LOG_PATH = sys.argv[1] if len(sys.argv) > 1 else "/tmp/fake_ai.log"
WEBHOOKS = {}
EVENTS = []


def short(secret):
    return hashlib.sha256((secret or "").encode()).hexdigest()[:8]


def record(**event):
    event["at"] = time.time()
    EVENTS.append(event)
    with open(LOG_PATH, "a") as handle:
        handle.write(json.dumps(event) + "\n")


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def reply(self, status, body):
        raw = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def body(self):
        if "chunked" in (self.headers.get("Transfer-Encoding") or "").lower():
            chunks = b""
            while True:
                size = int(self.rfile.readline().strip() or b"0", 16)
                if size == 0:
                    self.rfile.readline()
                    return chunks
                chunks += self.rfile.read(size)
                self.rfile.readline()
        size = int(self.headers.get("Content-Length") or 0)
        return self.rfile.read(size) if size else b""

    def do_GET(self):
        path = self.path.split("?")[0]
        if path == "/_log":
            return self.reply(200, EVENTS)
        if path == "/_webhook":
            return self.reply(200, WEBHOOKS)
        if path == "/models":
            key = self.headers.get("Authorization", "").removeprefix("Bearer ")
            if key not in DEEPSEEK_KEYS:
                record(api="deepseek", op="models", key=short(key), status=401)
                return self.reply(401, {"error": {"message": "invalid key"}})
            record(api="deepseek", op="models", key=short(key), status=200)
            return self.reply(200, {"data": [{"id": "deepseek-flash"}, {"id": "deepseek-v4-pro"}]})
        if path == "/api/v1/key":
            key = self.headers.get("Authorization", "").removeprefix("Bearer ")
            ok = key in OPENROUTER_KEYS
            record(api="openrouter", op="key", key=short(key), status=200 if ok else 401)
            return self.reply(200 if ok else 401, {"data": {"label": "test key"}} if ok else {"error": {"message": "invalid key"}})
        match = re.fullmatch(r"/v1beta/models/([^/:]+)", path)
        if match:
            key = self.headers.get("x-goog-api-key", "")
            ok = key in GEMINI_KEYS
            record(api="gemini", op="model", key=short(key), model=match[1], status=200 if ok else 403)
            return self.reply(200 if ok else 403, {"displayName": match[1]} if ok else {"error": {"message": "bad key"}})
        match = re.fullmatch(r"/bot([^/]+)/(\w+)", path)
        if match:
            return self.telegram(match[1], match[2], {})
        self.reply(404, {"error": "no existe"})

    def do_POST(self):
        path = self.path.split("?")[0]
        raw = self.body()
        if path == "/_reset":
            EVENTS.clear()
            WEBHOOKS.clear()
            open(LOG_PATH, "w").close()
            return self.reply(200, {"ok": True})
        if path == "/chat/completions":
            return self.deepseek(raw)
        if path == "/api/v1/chat/completions":
            return self.openrouter(raw)
        match = re.fullmatch(r"/v1beta/models/([^/:]+):generateContent", path)
        if match:
            return self.gemini(match[1], raw)
        match = re.fullmatch(r"/bot([^/]+)/(\w+)", path)
        if match:
            try:
                data = json.loads(raw) if raw[:1] == b"{" else {"_multipart": True}
            except ValueError:
                data = {}
            return self.telegram(match[1], match[2], data)
        self.reply(404, {"error": "no existe"})

    def deepseek(self, raw):
        key = self.headers.get("Authorization", "").removeprefix("Bearer ")
        data = json.loads(raw or b"{}")
        if key not in DEEPSEEK_KEYS:
            record(api="deepseek", op="chat", key=short(key), status=401)
            return self.reply(401, {"error": {"message": "invalid key"}})
        messages = data.get("messages", [])
        last = messages[-1] if messages else {}
        record(api="deepseek", op="chat", key=short(key), model=data.get("model"),
               thinking=data.get("thinking"), tools=len(data.get("tools", [])), status=200)
        if last.get("role") == "user" and "informacion" in (last.get("content") or "").lower() and data.get("tools"):
            call = {"id": "call_1", "type": "function", "function": {"name": "info_clinica", "arguments": "{}"}}
            return self.reply(200, {"choices": [{"message": {"role": "assistant", "content": "", "tool_calls": [call]}}]})
        text = f"[deepseek:{data.get('model')}] Hola, soy el asistente de la clinica."
        if last.get("role") == "tool":
            text = f"[deepseek:{data.get('model')}] Ya consulte los datos de la clinica."
        self.reply(200, {"choices": [{"message": {"role": "assistant", "content": text}}]})

    def openrouter(self, raw):
        key = self.headers.get("Authorization", "").removeprefix("Bearer ")
        data = json.loads(raw or b"{}")
        if key not in OPENROUTER_KEYS:
            record(api="openrouter", op="chat", key=short(key), status=401)
            return self.reply(401, {"error": {"message": "invalid key"}})
        messages = data.get("messages", [])
        last = messages[-1] if messages else {}
        record(api="openrouter", op="chat", key=short(key), model=data.get("model"),
               tools=len(data.get("tools", [])), title=self.headers.get("X-Title"), status=200)
        if last.get("role") == "user" and "informacion" in (last.get("content") or "").lower() and data.get("tools"):
            call = {"id": "or_call_1", "type": "function", "function": {"name": "info_clinica", "arguments": "{}"}}
            return self.reply(200, {"choices": [{"message": {"role": "assistant", "content": "", "tool_calls": [call]}}]})
        text = f"[openrouter:{data.get('model')}] Hola, soy el asistente de la clinica."
        if last.get("role") == "tool":
            text = f"[openrouter:{data.get('model')}] Ya consulte los datos de la clinica."
        self.reply(200, {"choices": [{"message": {"role": "assistant", "content": text}}]})

    def gemini(self, model, raw):
        key = self.headers.get("x-goog-api-key", "")
        if key not in GEMINI_KEYS:
            record(api="gemini", op="generate", key=short(key), model=model, status=403)
            return self.reply(403, {"error": {"message": "bad key"}})
        record(api="gemini", op="generate", key=short(key), model=model, status=200)
        self.reply(200, {"candidates": [{"content": {"role": "model",
                                                    "parts": [{"text": f"[gemini:{model}] Hola desde Gemini."}]}}]})

    def telegram(self, token, method, data):
        if token not in TG_TOKENS:
            record(api="telegram", op=method, token=short(token), status=401)
            return self.reply(401, {"ok": False, "error_code": 401, "description": "Unauthorized"})
        event = {"api": "telegram", "op": method, "token": short(token), "status": 200}
        if method == "getMe":
            record(**event)
            return self.reply(200, {"ok": True, "result": {"id": 1, "is_bot": True, "username": "clinica_e2e_bot"}})
        if method == "setWebhook":
            WEBHOOKS[token] = {"url": data.get("url"), "secret_token": data.get("secret_token")}
            event["url_ok"] = str(data.get("url", "")).startswith("http")
            event["secret_len"] = len(data.get("secret_token") or "")
            record(**event)
            return self.reply(200, {"ok": True, "result": True})
        if method == "getWebhookInfo":
            record(**event)
            hook = WEBHOOKS.get(token, {})
            return self.reply(200, {"ok": True, "result": {"url": hook.get("url", ""), "pending_update_count": 0}})
        if method == "deleteWebhook":
            WEBHOOKS.pop(token, None)
            record(**event)
            return self.reply(200, {"ok": True, "result": True})
        if method in {"sendMessage", "sendPhoto"}:
            event.update(chat_id=data.get("chat_id"), text=data.get("text") or data.get("caption"),
                         has_markup=bool(data.get("reply_markup")), multipart=bool(data.get("_multipart")))
            record(**event)
            return self.reply(200, {"ok": True, "result": {"message_id": int(time.time() * 1000) % 1000000}})
        if method == "answerCallbackQuery":
            record(**event)
            return self.reply(200, {"ok": True, "result": True})
        record(**event)
        self.reply(200, {"ok": True, "result": True})


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 18091), Handler).serve_forever()
