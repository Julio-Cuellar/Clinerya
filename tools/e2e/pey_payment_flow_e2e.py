#!/usr/bin/env python3
"""Prueba de punta a punta del flujo de pago de anticipos (CLINYA-2, plan v4.19) contra un stack LOCAL aislado.

Recorre la cadena completa con la aplicacion real, PostgreSQL real, RabbitMQ real y el servicio antifraude real
(el unico doble es el Pey simulado `fake_pey.py`; Pey solo tiene produccion y esta prueba JAMAS lo toca):

    medico acepta la solicitud (REST real) -> Automation publica appointment.request.resolved(PAYMENT_REQUIRED) por su
    outbox -> Payments acepta el intent -> payment.codi.queued -> Automation encola «Estamos generando tu QR de
    anticipo…» -> PRE_QR (antifraude real) -> renueva el hold en Agenda -> POST /codi/qr (Pey simulado) -> ISSUED ->
    payment.codi.issued -> Automation (AWAITING_PAYMENT + mensaje de WhatsApp con el QR en cola) ->
    webhook firmado de Pey -> bandeja -> RISK_PENDING -> fraud.assessment.requested -> worker antifraude real ->
    completed -> PAID -> payment.codi.confirmed -> A5 -> cita BOOKED.

Escenarios A–K: flujo de pago, credenciales, aislamiento entre clínicas y cifrado.
Python 3 estándar, sin dependencias. Usa `docker exec` para consultar PostgreSQL y RabbitMQ.

Uso:  python3 tools/e2e/pey_payment_flow_e2e.py [--keep] [--only A,B,...] [--skip-cleanup-start] [-v]
Salida: PASS/FAIL por aserciones; codigo de salida 0 solo si todas pasan. Ver tools/e2e/README.md.

Seguridad: el secreto del webhook es el de PRUEBA del stack (archivo `test-webhook-secret.txt`); no se imprime.
Todo lo sembrado lleva ids con prefijo `e2e0` (uuid) / webhook-id `msg_e2e_` / telefono 52559999xxxx y se borra al final.
"""
from __future__ import annotations

import argparse
import base64
import datetime as dt
import hashlib
import hmac
import json
import os
import pathlib
import re
import secrets
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

# ----------------------------------------------------------------------------------------------- configuracion

BASE = os.environ.get("E2E_BASE_URL", "http://localhost:18082")
PG_CONTAINER = os.environ.get("E2E_PG_CONTAINER", "clinerya-impl-postgres-1")
PG_DB = "clinerya_pc_e2e"
PG_USER = os.environ.get("E2E_PG_USER", "postgres")
RMQ_CONTAINER = os.environ.get("E2E_RABBIT_CONTAINER", "clinerya-impl-rabbitmq-1")
FAKEPEY_CONTAINER = os.environ.get("E2E_FAKEPEY_CONTAINER", "clinerya-impl-fakepey-1")
BACKEND_CONTAINER = "clinerya-impl-backend-1"
STACK_DIR = pathlib.Path(os.environ.get("E2E_STACK_DIR", pathlib.Path(__file__).resolve().parent / "stack-pc"))
FAKE_PEY_LOG = pathlib.Path(os.environ.get("E2E_FAKE_PEY_LOG", str(STACK_DIR / "fake_pey.log")))
LOGIN_EMAIL = os.environ.get("E2E_LOGIN_EMAIL", "demo@medicloud.local")
LOGIN_PASSWORD = os.environ.get("E2E_LOGIN_PASSWORD", "Demo12345!")  # usuario de desarrollo del stack aislado
SECOND_EMAIL = "pey-e2e-clinic-b@example.test"
SECOND_PASSWORD = "Pey-E2e-Only-Clinic-B-123!"
SECOND_NAME = "Clinica E2E Pey B"
WEBHOOK_PATH = "/api/v1/public/payments/pey/webhook"
KEYED_PATH = re.compile(re.escape(WEBHOOK_PATH) + r"/[A-Za-z0-9_-]{43}")
API_KEYS = {"A": "pey_test_clinic_a_A001", "B": "pey_test_clinic_b_B002"}
SECRET_FILES = {"A": "test-webhook-secret.txt", "B": "test-webhook-secret-b.txt"}
SETTINGS_FIELDS = {
    "hasApiKey", "apiKeyHint", "hasWebhookSecret", "webhookPath", "peyAccountRef", "cashBankAccountId",
    "active", "canActivate", "connectionVerifiedAt", "webhookVerifiedAt",
}

PREFIX = "e2e0"                               # prefijo de uuid de todo lo sembrado
WA_PHONE_PREFIX = "52559999"                  # telefonos de WhatsApp ficticios: 52559999 + 4 digitos por escenario

FIXED_DEPOSIT_CENTS = 15_050                  # $150.50: detecta cualquier redondeo o conversion a double
SERVICE_PRICE_PESOS = "600.00"
QR_TTL_SECONDS = 900
JOB_INTERVAL = 60                             # app.payments.jobs.interval-ms del stack
PEY_ACCOUNT_REF = "E2E-PEY-ACCOUNT"


def uid(tag: str = "") -> str:
    """uuid aleatorio con el prefijo e2e0 (para limpiar sin tocar nada ajeno)."""
    return str(uuid.UUID(PREFIX + uuid.uuid4().hex[4:]))


def fixture_id(label: str, suffix: str) -> str:
    return PREFIX + "0000-0000-4000-8000-" + label.lower() + suffix.zfill(11)


# ----------------------------------------------------------------------------------------------- reporte

class Report:
    def __init__(self, verbose: bool):
        self.verbose = verbose
        self.passed = 0
        self.failed = 0
        self.failures: list[str] = []
        self.notes: list[str] = []
        self.gaps: list[str] = []
        self.strict = False

    def section(self, title: str) -> None:
        print(f"\n=== {title}", flush=True)

    def check(self, name: str, ok: bool, detail: str = "") -> bool:
        if ok:
            self.passed += 1
            print(f"  PASS  {name}" + (f"  [{detail}]" if self.verbose and detail else ""), flush=True)
        else:
            self.failed += 1
            self.failures.append(name)
            print(f"  FAIL  {name}" + (f"  [{detail}]" if detail else ""), flush=True)
        return ok

    def eq(self, name: str, actual, expected) -> bool:
        return self.check(name, actual == expected, f"esperado={expected!r} real={actual!r}")

    def gap(self, name: str, ok: bool, ref: str, detail: str = "") -> bool:
        """Hueco CONOCIDO y documentado (hallazgo del informe): no falla la corrida salvo con --strict."""
        if self.strict:
            return self.check(f"{name} [{ref}]", ok, detail)
        if ok:
            self.passed += 1
            print(f"  PASS  {name}  (el hueco {ref} ya esta cerrado)", flush=True)
            return True
        self.gaps.append(f"{ref}: {name}")
        print(f"  HUECO {name}  [{ref}]" + (f"  {detail}" if detail else ""), flush=True)
        return False

    def note(self, text: str) -> None:
        self.notes.append(text)
        print(f"  NOTA  {text}", flush=True)


R: Report


# ----------------------------------------------------------------------------------------------- docker / SQL

def run(cmd: list[str], stdin: str | None = None, timeout: int = 120) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, input=stdin, capture_output=True, text=True, timeout=timeout)


def psql_raw(sql: str) -> str:
    p = run(["docker", "exec", "-i", PG_CONTAINER, "psql", "-X", "-q", "-tA", "-U", PG_USER, "-d", PG_DB,
             "-v", "ON_ERROR_STOP=1", "-v", "VERBOSITY=sqlstate"], stdin=sql)
    if p.returncode != 0:
        state = re.search(r"ERROR:\s+([0-9A-Z]{5})\b", p.stderr)
        raise RuntimeError(f"psql falló (salida {p.returncode}, SQLSTATE {state[1] if state else 'no disponible'})")
    return p.stdout


def q(sql: str) -> list[dict]:
    """Ejecuta un SELECT y devuelve filas como diccionarios (json)."""
    out = psql_raw(f"SELECT coalesce(json_agg(t), '[]'::json) FROM ({sql.rstrip().rstrip(';')}) t;")
    return json.loads(out.strip() or "[]")


def q1(sql: str) -> dict | None:
    rows = q(sql)
    return rows[0] if rows else None


def ex(sql: str) -> None:
    psql_raw(sql)


def L(value) -> str:
    """Literal SQL seguro para los valores que genera este script."""
    if value is None:
        return "NULL"
    if isinstance(value, bool):
        return "TRUE" if value else "FALSE"
    if isinstance(value, (int, float)):
        return str(value)
    return "'" + str(value).replace("'", "''") + "'"


def ts(value: str | None) -> dt.datetime | None:
    if value is None:
        return None
    parsed = dt.datetime.fromisoformat(value)
    return parsed if parsed.tzinfo else parsed.replace(tzinfo=dt.timezone.utc)


def db_now() -> dt.datetime:
    return ts(q1("SELECT now() AS n")["n"])


def queue_stats() -> dict[str, tuple[int, int]]:
    p = run(["docker", "exec", RMQ_CONTAINER, "rabbitmqctl", "list_queues", "-q", "name", "messages", "consumers"])
    if p.returncode != 0:
        raise RuntimeError("no se pudieron consultar las colas de RabbitMQ")
    stats = {}
    for line in p.stdout.splitlines():
        parts = line.split()
        if len(parts) == 3 and parts[1].isdigit():
            stats[parts[0]] = (int(parts[1]), int(parts[2]))
    return stats


def dlq_depth() -> dict[str, int]:
    return {name: msgs for name, (msgs, _c) in queue_stats().items() if name.endswith(".dlq") or ".dlq" in name}


# ----------------------------------------------------------------------------------------------- Pey simulado

class PeyLog:
    """Lee fake_pey.log desde un desplazamiento (solo las lineas de esta corrida)."""
    LINE = re.compile(r"^(POST|GET) (\S+)(?: amount=(\S+) exp=(\S+) meta=(\S+) key=(\S+))?$")

    def __init__(self) -> None:
        self.offset = FAKE_PEY_LOG.stat().st_size if FAKE_PEY_LOG.exists() else 0

    def entries(self) -> list[dict]:
        if not FAKE_PEY_LOG.exists():
            return []
        with FAKE_PEY_LOG.open("rb") as handle:
            handle.seek(self.offset)
            text = handle.read().decode("utf-8", "replace")
        out = []
        for line in text.splitlines():
            m = self.LINE.match(line.strip())
            if not m:
                continue
            meta = m.group(5) or ""
            intent = re.search(r"([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})", meta)
            out.append({"method": m.group(1), "path": m.group(2), "amount": m.group(3), "exp": m.group(4),
                        "key_hint": m.group(6), "intent": intent.group(1) if intent else None})
        return out

    def posts_for(self, intent_id: str) -> list[dict]:
        return [e for e in self.entries() if e["method"] == "POST" and e["path"] == "/codi/qr"
                and e["intent"] == intent_id]


# ----------------------------------------------------------------------------------------------- HTTP / webhook

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


LOCAL_HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())


def http(method: str, url: str, body: bytes | None = None, headers: dict | None = None, timeout: int = 30):
    parts = urllib.parse.urlsplit(url)
    if parts.scheme != "http" or parts.hostname not in {"localhost", "127.0.0.1", "::1"}:
        raise RuntimeError("la prueba requiere una URL HTTP local")
    req = urllib.request.Request(url, data=body, method=method, headers=headers or {})
    try:
        with LOCAL_HTTP.open(req, timeout=timeout) as resp:
            return resp.status, resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as err:
        with err:
            return err.code, err.read().decode("utf-8", "replace")


def test_webhook_secret(label: str) -> str:
    secret = (STACK_DIR / SECRET_FILES[label]).read_text().strip()
    if not secret.startswith("whsec_") or not base64.b64decode(
            secret.removeprefix("whsec_"), validate=True).startswith(b"secreto inventado de prueba Pey "):
        raise RuntimeError("el archivo de webhook debe contener el secreto ficticio del stack-pc")
    return secret


def pesos_text(cents: int) -> str:
    """Centavos -> pesos decimales exactos como los manda Pey (15050 -> 150.5, 14000 -> 140)."""
    text = f"{cents // 100}.{cents % 100:02d}".rstrip("0").rstrip(".")
    return text


def webhook_body(tx: str, charge: str, cents: int, intent_id: str | None, paid_at: int | None = None,
                 event: str = "codi.qr.payment_received") -> str:
    meta = f',"metadata":{{"externalMetadata":{{"intentId":"{intent_id}"}}}}' if intent_id else ""
    paid = paid_at if paid_at is not None else int(time.time())
    return (f'{{"type":"{event}","transactionId":"{tx}","codiQrId":"{charge}","amount":{pesos_text(cents)},'
            f'"datePaid":{paid}{meta}}}')


def send_webhook(path: str, key: bytes, body: str, webhook_id: str | None = None, sign: bool = True,
                 timestamp: int | None = None, headers: bool = True):
    wid = webhook_id or ("msg_e2e_" + uuid.uuid4().hex[:12])
    stamp = str(timestamp if timestamp is not None else int(time.time()))
    raw = body.encode()
    hdrs = {"Content-Type": "application/json"}
    if headers:
        digest = hmac.new(key, f"{wid}.{stamp}.".encode() + raw, hashlib.sha256).digest()
        hdrs.update({"webhook-id": wid, "webhook-timestamp": stamp,
                     "webhook-signature": "v1," + base64.b64encode(digest).decode() if sign else "v1,AAAA"})
    status, text = http("POST", BASE + path, raw, hdrs)
    return wid, status, text


# ----------------------------------------------------------------------------------------------- esperas

def wait_for(fn, timeout: float, interval: float = 0.5):
    """Repite fn() hasta que devuelve algo verdadero; devuelve ese valor o None si vence el plazo."""
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        last = fn()
        if last:
            return last
        time.sleep(interval)
    return None


class StatusWatcher(threading.Thread):
    """Sondea el estado del intent de una solicitud y guarda los estados distintos que alcanza a ver."""

    def __init__(self, request_id: str, hold_id: str | None = None):
        super().__init__(daemon=True)
        self.request_id = request_id
        self.hold_id = hold_id
        self.seen: list[str] = []
        self.stop_flag = False

    def run(self) -> None:
        while not self.stop_flag:
            try:
                row = q1(f"SELECT status FROM payments.payment_intents WHERE appointment_request_id = {L(self.request_id)}"
                         " ORDER BY attempt_number DESC LIMIT 1")
            except Exception:  # pragma: no cover - el sondeo es solo informativo
                row = None
            if row and (not self.seen or self.seen[-1] != row["status"]):
                self.seen.append(row["status"])
            time.sleep(0.05)


# ----------------------------------------------------------------------------------------------- siembra y limpieza

def api_json(method: str, path: str, expected: int, operation: str, data=None, token: str | None = None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    body = json.dumps(data).encode() if data is not None else None
    status, text = http(method, BASE + path, body, headers)
    if status != expected:
        raise RuntimeError(f"{operation} falló (HTTP {status}, esperado {expected})")
    try:
        return json.loads(text), text
    except ValueError:
        raise RuntimeError(f"{operation} devolvió un cuerpo que no es JSON") from None


def backend_logs(since: str) -> str:
    logs = run(["docker", "logs", "--since", since, BACKEND_CONTAINER])
    if logs.returncode != 0:
        raise RuntimeError("no se pudieron leer los logs del backend")
    return logs.stdout + "\n" + logs.stderr


def login(email: str, password: str) -> dict:
    session, _ = api_json("POST", "/api/v1/auth/login", 200, "inicio de sesión de prueba",
                          {"email": email, "password": password})
    return session


def second_clinic_session() -> dict:
    existing = q1(f"SELECT id FROM users.users WHERE email = {L(SECOND_EMAIL)}")
    if existing is None:
        since = dt.datetime.now(dt.timezone.utc).isoformat()
        api_json("POST", "/api/v1/users/register", 201, "registro público de la clínica B",
                 {"email": SECOND_EMAIL, "password": SECOND_PASSWORD,
                  "fullName": "Titular de prueba Pey B", "clinicName": SECOND_NAME})
        pattern = re.compile(r"\[VERIFICACION-DEV\] Código para '" + re.escape(SECOND_EMAIL)
                             + r"' \(válido hasta [^)]*\): ([A-Z0-9]{6})\b")
        code = wait_for(lambda: pattern.search(backend_logs(since)), 20)
        if not code:
            raise RuntimeError("no apareció el código de registro de B en VERIFICACION-DEV")
        api_json("POST", "/api/v1/users/verify-email", 200, "verificación de la clínica B",
                 {"email": SECOND_EMAIL, "token": code[1]})
    return login(SECOND_EMAIL, SECOND_PASSWORD)


class World:
    """Sesión del titular y datos de prueba independientes por clínica."""

    def __init__(self, label: str, session: dict) -> None:
        self.label = label
        self.token = session["token"]
        self.patient = fixture_id(label, "2")
        self.service = fixture_id(label, "1")
        self.bank = fixture_id(label, "3")
        self.api_key = API_KEYS[label]
        self.webhook_secret = test_webhook_secret(label)
        self.webhook_key = base64.b64decode(self.webhook_secret.removeprefix("whsec_"), validate=True)
        self.webhook_path = ""
        owner = L(session["user"]["id"])
        clinic = wait_for(lambda: q1(f"SELECT id FROM clinics.clinics WHERE owner_user_id = {owner} AND is_active "
                                     "ORDER BY created_at LIMIT 1"), 20)
        if not clinic:
            raise RuntimeError(f"la clínica {label} de la sesión de prueba no está activa")
        self.clinic = clinic["id"]
        self.settings_path = f"/api/v1/clinics/{self.clinic}/payments/pey/settings"
        if label == "B":
            api_json("PUT", f"/api/v1/clinics/{self.clinic}/setup", 200, "alta del médico de prueba de B",
                     {"name": SECOND_NAME, "timezone": "UTC", "responsibleDoctorName": "Titular de prueba Pey B",
                      "responsibleDoctorProfessionalLicense": "99990002", "ownerIsResponsibleDoctor": True},
                     self.token)
        doctor = q1(f"SELECT cs.id, cs.user_id FROM staff.clinic_staff cs JOIN staff.doctor_profiles dp "
                    f"ON dp.clinic_staff_id = cs.id WHERE cs.clinic_id = {L(self.clinic)} "
                    f"AND cs.user_id = {owner} AND cs.is_active")
        if not doctor:
            raise RuntimeError(f"el titular de la clínica {label} no tiene perfil médico activo")
        self.doctor = doctor["id"]
        self.owns_settings = False
        self.created_policy = False

    def seed_fixed(self) -> None:
        c = L(self.clinic)
        # La gestion de integraciones depende del plan (PRO+): una clinica recien registrada no tiene plan hasta pagar.
        ex(f"INSERT INTO billing.clinic_entitlements (clinic_id, plan_code, status) VALUES ({c}, 'MAX', 'ACTIVE') "
           f"ON CONFLICT (clinic_id) DO UPDATE SET plan_code = 'MAX', status = 'ACTIVE', updated_at = now()")
        # El plan se lee con una cache de TTL corto: se espera a que el permiso sea visible antes de seguir.
        visible = wait_for(lambda: http("GET", BASE + self.settings_path, None,
                                        {"Authorization": f"Bearer {self.token}"})[0] != 403, 120, 3)
        if not visible:
            raise RuntimeError(f"la clínica {self.label} no obtuvo permiso de integraciones tras asignar el plan")
        # Horario de atencion de 7 dias (Agenda lo exige al agendar la cita pagada).
        days = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"]
        for index, day in enumerate(days):
            ex(f"INSERT INTO agenda.clinic_schedules (id, clinic_id, day_of_week, open, start_time, end_time) VALUES "
               f"({L(fixture_id(self.label, f'd{index}'))}, {c}, {L(day)}, TRUE, '00:00', '23:59') "
               f"ON CONFLICT (clinic_id, day_of_week) DO NOTHING")
        # Servicio de catalogo (precio fijo; visible para el asistente: lo exige la cotizacion de anticipo).
        ex(f"INSERT INTO treatments.treatment_catalog_items (id, clinic_id, name, description, category, default_price, "
           f"pricing_type, active, available_in_assistant, estimated_duration_minutes, created_at, updated_at) VALUES "
           f"({L(self.service)}, {c}, 'E2E Consulta con anticipo', 'Consulta de prueba de punta a punta del anticipo', "
           f"'E2E', {SERVICE_PRICE_PESOS}, 'FIXED', TRUE, TRUE, 30, now(), now()) "
           f"ON CONFLICT (id) DO UPDATE SET active = TRUE, available_in_assistant = TRUE, default_price = {SERVICE_PRICE_PESOS}")
        # Paciente con telefono de 10 digitos.
        ex(f"INSERT INTO patients.patients (id, clinic_id, first_name, last_name_paterno, last_name_materno, gender, "
           f"date_of_birth, phone, created_at, updated_at) VALUES ({L(self.patient)}, {c}, 'E2E', 'Pagos', 'Prueba', "
           f"'FEMALE', '1991-05-05', {L('559999001' + str(1 if self.label == 'A' else 2))}, now(), now()) "
           "ON CONFLICT (id) DO NOTHING")
        policy = q1(f"SELECT enabled, mode, fixed_amount_cents, qr_ttl_seconds FROM payments.deposit_policies WHERE clinic_id = {c}")
        if policy is None:
            ex(f"INSERT INTO payments.deposit_policies (clinic_id, enabled, mode, fixed_amount_cents, qr_ttl_seconds) "
               f"VALUES ({c}, TRUE, 'FIXED', {FIXED_DEPOSIT_CENTS}, {QR_TTL_SECONDS})")
            self.created_policy = True
        elif policy != {"enabled": True, "mode": "FIXED", "fixed_amount_cents": FIXED_DEPOSIT_CENTS,
                        "qr_ttl_seconds": QR_TTL_SECONDS}:
            raise RuntimeError(f"la clínica {self.label} ya tiene otra política de depósito")

    def settings(self, method: str = "GET", suffix: str = "", data=None):
        return api_json(method, self.settings_path + suffix, 200,
                        f"{method} settings{suffix} de la clínica {self.label}", data, self.token)

    def claim_settings(self) -> None:
        """Comprueba que las filas existentes pertenecen al E2E antes de reemplazarlas o limpiarlas."""
        c = L(self.clinic)
        credentials = q1(f"SELECT api_key_fingerprint FROM payments.clinic_pey_credentials WHERE clinic_id = {c}")
        account = q1(f"SELECT pey_account_ref, cash_bank_account_id FROM payments.clinic_pey_accounts WHERE clinic_id = {c}")
        if credentials and credentials["api_key_fingerprint"] != hashlib.sha256(self.api_key.encode()).hexdigest():
            raise RuntimeError(f"la clínica {self.label} ya tiene credenciales ajenas al E2E")
        if account and account != {"pey_account_ref": self.account_ref, "cash_bank_account_id": self.bank}:
            raise RuntimeError(f"la clínica {self.label} ya tiene una cuenta de Pey ajena al E2E")
        self.owns_settings = True

    def clear_settings(self) -> None:
        c = L(self.clinic)
        ex(f"""
        BEGIN;
        DELETE FROM payments.pey_settings_audit WHERE clinic_id = {c};
        DELETE FROM payments.clinic_pey_accounts WHERE clinic_id = {c};
        DELETE FROM payments.clinic_pey_credentials WHERE clinic_id = {c};
        COMMIT;
        """)

    @property
    def account_ref(self) -> str:
        """El identificador de cuenta de Pey es unico en toda la plataforma: cada clinica usa el suyo."""
        return f"{PEY_ACCOUNT_REF}-{self.label}"

    def ensure_bank(self) -> None:
        """Cuenta elegible real de Contabilidad. Pey se configura exclusivamente por HTTP."""
        c = L(self.clinic)
        ex(f"""
        INSERT INTO accounting.bank_accounts (id, clinic_id, active, opening_balance, opening_date, created_at,
            updated_at, currency, account_code, alias, bank_name, account_type, account_kind)
        VALUES ({L(self.bank)}, {c}, TRUE, 0, CURRENT_DATE, now(), now(), 'MXN', '1020',
            'E2E CoDi', 'Banco de prueba', 'DEBIT', 'BANK')
        ON CONFLICT (id) DO NOTHING;
        """)

    def configure_pey(self) -> None:
        self.claim_settings()
        c = L(self.clinic)
        self.ensure_bank()
        banks, _ = self.settings(suffix="/bank-accounts")
        if not isinstance(banks, list) or not any(bank.get("id") == self.bank for bank in banks):
            raise RuntimeError(f"la cuenta de prueba de {self.label} no aparece entre las elegibles de CoDi")
        credentials, _ = self.settings("PUT", "/credentials", {"apiKey": self.api_key, "webhookSecret": self.webhook_secret})
        self.webhook_path = credentials.get("webhookPath") or ""
        if not KEYED_PATH.fullmatch(self.webhook_path):
            raise RuntimeError(f"PUT credentials de {self.label} no devolvió un webhookPath válido")
        account, _ = self.settings("PUT", "/account",
                                   {"peyAccountRef": self.account_ref, "cashBankAccountId": self.bank, "active": True})
        if account.get("active") is not True or account.get("webhookPath") != self.webhook_path:
            raise RuntimeError(f"PUT account de {self.label} no activó la cuenta o cambió la ruta del webhook")

    def send_webhook(self, body: str, **kwargs):
        key = kwargs.pop("key", self.webhook_key)
        return send_webhook(self.webhook_path, key, body, **kwargs)

    def new_request(self, day_offset: int, hour: int, phone: str) -> dict:
        """Solicitud de cita de Automation en PENDING con su hold de Agenda vigente (hora civil = UTC en este stack)."""
        c, rid, conv, hold = L(self.clinic), uid(), uid(), uid()
        start = (dt.datetime.now(dt.timezone.utc).date() + dt.timedelta(days=day_offset))
        start_at = dt.datetime.combine(start, dt.time(hour, 0))
        end_at = start_at + dt.timedelta(minutes=30)
        ex(f"""
        INSERT INTO automation.conversations (id, clinic_id, phone, state, patient_id, patient_name, doctor_staff_id,
            doctor_name, request_id, created_at, last_activity_at)
        VALUES ({L(conv)}, {c}, {L(phone)}, 'ESPERANDO_MEDICO', {L(self.patient)}, 'E2E Pagos', {L(self.doctor)},
            'Doctor Demo', {L(rid)}, (now() AT TIME ZONE 'UTC'), (now() AT TIME ZONE 'UTC'));
        INSERT INTO agenda.slot_holds (id, clinic_id, doctor_staff_id, start_at, end_at, expires_at, reference, status, created_at)
        VALUES ({L(hold)}, {c}, {L(self.doctor)}, {L(start_at.isoformat(sep=' '))}, {L(end_at.isoformat(sep=' '))},
            (now() AT TIME ZONE 'UTC') + interval '30 minutes', {L(rid)}, 'ACTIVE', (now() AT TIME ZONE 'UTC'));
        INSERT INTO automation.appointment_requests (id, clinic_id, conversation_id, patient_id, patient_name, patient_phone,
            doctor_staff_id, doctor_name, start_at, end_at, hold_id, status, created_at, service_id)
        VALUES ({L(rid)}, {c}, {L(conv)}, {L(self.patient)}, 'E2E Pagos', {L(phone)}, {L(self.doctor)}, 'Doctor Demo',
            {L(start_at.isoformat(sep=' '))}, {L(end_at.isoformat(sep=' '))}, {L(hold)}, 'PENDING',
            (now() AT TIME ZONE 'UTC'), {L(self.service)});
        """)
        return {"request": rid, "conversation": conv, "hold": hold, "start": start_at, "end": end_at, "phone": phone}

    # --- sesion del medico -------------------------------------------------------------------------------
    def accept(self, request_id: str):
        return http("POST", f"{BASE}/api/v1/clinics/{self.clinic}/appointment-requests/{request_id}/accept", b"",
                    {"Authorization": f"Bearer {self.token}", "Content-Type": "application/json"})

    # --- limpieza ------------------------------------------------------------------------------------------
    def cleanup_fixtures(self) -> None:
        if self.owns_settings:
            self.clear_settings()
            ex(f"DELETE FROM accounting.bank_accounts WHERE id = {L(self.bank)} AND clinic_id = {L(self.clinic)}")
        if self.created_policy:
            ex(f"DELETE FROM payments.deposit_policies WHERE clinic_id = {L(self.clinic)}")
        ex(f"DELETE FROM agenda.clinic_schedules WHERE clinic_id = {L(self.clinic)} AND id::text LIKE '{PREFIX}%'")
        ex(f"DELETE FROM treatments.treatment_catalog_items WHERE id = {L(self.service)} AND clinic_id = {L(self.clinic)}")
        ex(f"DELETE FROM patients.patients WHERE id = {L(self.patient)} AND clinic_id = {L(self.clinic)}")


def cleanup_flow(run_started: dt.datetime) -> None:
    """Borra solicitudes y efectos sembrados por el E2E en su base aislada."""
    ex(f"""
        BEGIN;
        CREATE TEMP TABLE e2e_req AS SELECT id, appointment_id, hold_id, conversation_id
            FROM automation.appointment_requests WHERE id::text LIKE '{PREFIX}%';
        CREATE TEMP TABLE e2e_int AS SELECT id FROM payments.payment_intents
            WHERE appointment_request_id IN (SELECT id FROM e2e_req);
        CREATE TEMP TABLE e2e_app AS SELECT id FROM agenda.appointments
            WHERE id IN (SELECT appointment_id FROM e2e_req WHERE appointment_id IS NOT NULL)
               OR patient_id IN ({L(fixture_id("A", "2"))}, {L(fixture_id("B", "2"))});
        CREATE TEMP TABLE e2e_ticket AS SELECT id FROM cash.cash_tickets
            WHERE source = 'PEY' AND source_ref IN (SELECT id FROM e2e_int);
        CREATE TEMP TABLE e2e_journal AS SELECT id FROM accounting.journal_entries
            WHERE source_event_type = 'PagoRegistrado'
              AND description IN (SELECT 'Cobro registrado en caja - ticket ' || id::text FROM e2e_ticket);
        DELETE FROM accounting.journal_lines WHERE journal_entry_id IN (SELECT id FROM e2e_journal);
        DELETE FROM accounting.journal_entries WHERE id IN (SELECT id FROM e2e_journal);
        DELETE FROM cash.cash_payment_lines WHERE ticket_id IN (SELECT id FROM e2e_ticket);
        DELETE FROM cash.cash_tickets WHERE id IN (SELECT id FROM e2e_ticket);
        DELETE FROM notifications.notifications WHERE source_module = 'PAYMENTS'
            AND source_key IN (SELECT 'PAYMENT_CASE_' || id::text FROM payments.payment_review_cases
                               WHERE intent_id IN (SELECT id FROM e2e_int));
        DELETE FROM payments.payment_review_case_log WHERE case_id IN
            (SELECT id FROM payments.payment_review_cases WHERE intent_id IN (SELECT id FROM e2e_int));
        DELETE FROM payments.payment_review_cases WHERE intent_id IN (SELECT id FROM e2e_int);
        DELETE FROM payments.payment_transactions WHERE intent_id IN (SELECT id FROM e2e_int);
        DELETE FROM payments.fraud_reviews WHERE payment_intent_id IN (SELECT id FROM e2e_int);
        DELETE FROM payments.pey_webhook_inbox WHERE starts_with(webhook_id, 'msg_e2e_')
            OR payment_intent_id IN (SELECT id FROM e2e_int) OR intent_ref IN (SELECT id FROM e2e_int);
        DELETE FROM payments.payment_intents WHERE id IN (SELECT id FROM e2e_int);
        DELETE FROM payments.consumed_commands WHERE request_id IN (SELECT id FROM e2e_req);
        DELETE FROM automation.appointment_reminders WHERE appointment_id IN (SELECT id FROM e2e_app);
        DELETE FROM automation.outbound_messages WHERE phone LIKE '{WA_PHONE_PREFIX}%';
        DELETE FROM automation.chat_messages WHERE phone LIKE '{WA_PHONE_PREFIX}%';
        DELETE FROM automation.chat_contacts WHERE phone LIKE '{WA_PHONE_PREFIX}%';
        DELETE FROM automation.appointment_requests WHERE id IN (SELECT id FROM e2e_req);
        DELETE FROM automation.conversations WHERE id IN (SELECT conversation_id FROM e2e_req) OR phone LIKE '{WA_PHONE_PREFIX}%';
        DELETE FROM agenda.slot_holds WHERE id::text LIKE '{PREFIX}%' OR id IN (SELECT hold_id FROM e2e_req);
        DELETE FROM agenda.appointments WHERE id IN (SELECT id FROM e2e_app);
        DELETE FROM automation.consumed_events WHERE created_at >= {L(run_started.isoformat())};
        COMMIT;
    """)


# ----------------------------------------------------------------------------------------------- consultas de estado

def intent_of(request_id: str) -> dict | None:
    return q1(f"SELECT * FROM payments.payment_intents WHERE appointment_request_id = {L(request_id)} "
              "ORDER BY attempt_number DESC LIMIT 1")


def request_row(request_id: str) -> dict:
    return q1(f"SELECT * FROM automation.appointment_requests WHERE id = {L(request_id)}")


def intent_status(request_id: str) -> str | None:
    row = intent_of(request_id)
    return row["status"] if row else None


def wait_intent_status(request_id: str, wanted: set[str], timeout: float) -> dict | None:
    return wait_for(lambda: (lambda i: i if i and i["status"] in wanted else None)(intent_of(request_id)), timeout, 0.4)


def hold_updates() -> int:
    """UPDATEs acumulados sobre agenda.slot_holds (pg_stat): sirve para probar que Payments renovo el hold."""
    time.sleep(1.5)
    return int(q1("SELECT n_tup_upd AS n FROM pg_stat_user_tables WHERE relid = 'agenda.slot_holds'::regclass")["n"])


def count(sql: str) -> int:
    return int(q1(f"SELECT count(*) AS n FROM ({sql}) s")["n"])


def case_notified(intent_id: str, case_type: str) -> bool:
    return bool(wait_for(lambda: q1(
        "SELECT 1 FROM notifications.notifications n JOIN payments.payment_review_cases c "
        "ON n.source_key = 'PAYMENT_CASE_' || c.id::text WHERE n.source_module = 'PAYMENTS' "
        f"AND c.intent_id = {L(intent_id)} AND c.case_type = {L(case_type)}"), 15))


# ----------------------------------------------------------------------------------------------- escenarios

def issue_intent(world: World, label: str, day_offset: int, hour: int, phone: str) -> dict:
    """Siembra una solicitud, el medico la acepta por REST y espera a que el intent llegue a ISSUED."""
    req = world.new_request(day_offset, hour, phone)
    rid = req["request"]
    holds_updated_before = hold_updates()
    watcher = StatusWatcher(rid, req["hold"])
    watcher.start()
    try:
        status, text = world.accept(rid)
        if not R.eq(f"{label}: el medico acepta la solicitud (REST real) -> 200", status, 200):
            return {**req, "intent": None}
        body = json.loads(text)
        R.eq(f"{label}: la solicitud queda AWAITING_PAYMENT en Automation", body.get("status"), "AWAITING_PAYMENT")
        outbox_row = request_row(rid)
        R.eq(f"{label}: la solicitud guarda el anticipo cotizado en centavos",
             outbox_row["deposit_cents"], FIXED_DEPOSIT_CENTS)
        intent = wait_intent_status(rid, {"ISSUED", "UNKNOWN", "ISSUE_FAILED", "REVIEW_REQUIRED"}, 40)
    finally:
        watcher.stop_flag = True
        watcher.join(timeout=3)
    R.note(f"{label}: estados del intent observados por sondeo = {watcher.seen}")
    time.sleep(2)   # las estadisticas de PostgreSQL se vuelcan con un breve retraso
    renewed = hold_updates() - holds_updated_before
    R.check(f"{label}: el hold se renueva dos veces (Automation al aceptar y renewHold de Payments al emitir)",
            renewed >= 2 or intent is None, f"UPDATEs sobre agenda.slot_holds durante el escenario = {renewed}")
    req["intent"] = intent
    if intent is None:
        R.check(f"{label}: Payments crea el intent y lo lleva a ISSUED/UNKNOWN en 40 s", False,
                f"estado={intent_status(rid)}")
    return req


def scenario_a(world: World, peylog: PeyLog) -> None:
    R.section("A. Camino feliz: aceptar -> intent -> PRE_QR -> Pey -> ISSUED -> webhook -> PAID -> cita BOOKED")
    req = issue_intent(world, "A", 2, 10, WA_PHONE_PREFIX + "0001")
    rid, intent = req["request"], req["intent"]
    if not R.eq("A: intent ISSUED", intent and intent["status"], "ISSUED"):
        return
    iid = intent["id"]
    R.eq("A: monto del intent en centavos (long)", intent["amount_cents"], FIXED_DEPOSIT_CENTS)
    R.eq("A: canal por defecto QR", intent["channel"], "QR")
    R.eq("A: intento 1", intent["attempt_number"], 1)
    R.check("A: pey_charge_id lo asigna Pey", bool(intent["pey_charge_id"]) and intent["pey_charge_id"].startswith("FAKEQR"),
            str(intent["pey_charge_id"]))
    R.check("A: qr_payload guardado con el monto exacto", bool(intent["qr_payload"]) and f"AMOUNT-{pesos_text(FIXED_DEPOSIT_CENTS)}" in intent["qr_payload"])
    R.check("A: patient_hmac seudonimo de 64 hex (no el id del paciente)", bool(re.fullmatch(r"[0-9a-f]{64}", intent["patient_hmac"] or "")))
    R.eq("A: doctor y hold viajan en el intent", (intent["doctor_staff_id"], intent["hold_id"]), (world.doctor, req["hold"]))
    expires = ts(intent["expires_at"])
    R.check(f"A: expires_at = emision + {QR_TTL_SECONDS} s de la politica", expires is not None
            and abs((expires - ts(intent["updated_at"])).total_seconds() - QR_TTL_SECONDS) < 30,
            f"expires={intent['expires_at']} updated={intent['updated_at']}")
    pre = q(f"SELECT stage, decision, policy_version FROM payments.fraud_reviews WHERE payment_intent_id = {L(iid)} ORDER BY stage")
    R.eq("A: una evaluacion PRE_QR del antifraude real con ALLOW", [(r["stage"], r["decision"]) for r in pre], [("PRE_QR", "ALLOW")])
    R.check("A: la evaluacion salio del servicio real (policy_version no vacia)", bool(pre) and bool(pre[0]["policy_version"]), str(pre))
    cmd = q1(f"SELECT outcome FROM payments.consumed_commands WHERE request_id = {L(rid)}")
    R.eq("A: comando consumido con resultado CREATED (idempotencia por eventId)", cmd and cmd["outcome"], "CREATED")
    hold_after = q1(f"SELECT status, expires_at FROM agenda.slot_holds WHERE id = {L(req['hold'])}")
    R.eq("A: el hold sigue ACTIVE", hold_after["status"], "ACTIVE")
    hold_exp = ts(hold_after["expires_at"])  # civil UTC naive -> UTC
    R.check("A: el hold sigue vigente y cubre la vigencia del QR",
            hold_exp is not None and hold_exp >= expires, f"hold={hold_after['expires_at']} qr={intent['expires_at']}")
    posts = peylog.posts_for(iid)
    R.eq("A: exactamente UNA llamada POST /codi/qr a Pey por este intent", len(posts), 1)
    if posts:
        R.eq("A: monto enviado a Pey en pesos exactos (150.5, sin float ni centavos)", posts[0]["amount"], pesos_text(FIXED_DEPOSIT_CENTS))
        R.eq("A: expiration enviada a Pey = qr_ttl de la politica", posts[0]["exp"], str(QR_TTL_SECONDS))
        R.check("A: metadata.intentId correlaciona el intent", posts[0]["intent"] == iid)
    # Automation consume payment.codi.issued
    adopted = wait_for(lambda: (lambda r: r if r["active_intent_id"] == iid and r["status"] == "AWAITING_PAYMENT" else None)(request_row(rid)), 20)
    R.check("A: Automation adopto el intent (active_intent_id) y sigue en AWAITING_PAYMENT", adopted is not None,
            str({k: request_row(rid)[k] for k in ("status", "active_intent_id", "active_attempt", "payment_event_adopted")}))
    if adopted:
        R.eq("A: active_attempt = 1", adopted["active_attempt"], 1)
        R.check("A: payment_event_adopted = true", adopted["payment_event_adopted"] is True)
    msg = wait_for(lambda: q1(f"SELECT body, status, phone, created_at FROM automation.outbound_messages "
                              f"WHERE phone = {L(req['phone'])} AND body LIKE '%FAKE-CODI-QR%' ORDER BY created_at LIMIT 1"), 20)
    R.check("A: mensaje de WhatsApp con el codigo QR encolado en automation.outbound_messages", msg is not None)
    if msg:
        R.check("A: el mensaje trae el monto en pesos ($150.50)", "$150.50" in msg["body"])
        R.check("A: el mensaje trae el codigo del QR", intent["qr_payload"] in msg["body"])
    # El destino real del mensaje (Meta) no esta disponible: no debe haber mensajes duplicados del QR
    R.eq("A: un solo mensaje con el QR", count(f"SELECT 1 FROM automation.outbound_messages WHERE phone = {L(req['phone'])} AND body LIKE '%FAKE-CODI-QR%'"), 1)

    # Imagen del QR: Pey la entrega con generateImage=true y Payments la guarda como PNG; el mensaje no la retiene.
    image = q1(f"SELECT encode(substring(qr_image from 1 for 8), 'hex') AS sig, octet_length(qr_image) AS n "
               f"FROM payments.payment_intents WHERE id = {L(iid)}")
    R.check("A: el intent guarda la imagen PNG del QR que devolvio Pey (firma PNG)",
            image is not None and image["sig"] == "89504e470d0a1a0a", str(image))
    settled = wait_for(lambda: count(f"SELECT 1 FROM automation.outbound_messages WHERE phone = {L(req['phone'])} "
                                     f"AND status = 'PENDING'") == 0, 20)
    R.check("A: el mensaje del QR llego a un estado terminal", bool(settled))
    R.eq("A: ningun mensaje terminal retiene la imagen del QR (no queda copia del cobro)",
         count(f"SELECT 1 FROM automation.outbound_messages WHERE phone = {L(req['phone'])} AND image_png IS NOT NULL"), 0)

    # ---- webhook firmado
    tx = "01E2E" + uuid.uuid4().hex[:20].upper()
    body = webhook_body(tx, intent["pey_charge_id"], FIXED_DEPOSIT_CENTS, iid)
    watcher = StatusWatcher(rid)
    watcher.start()
    wid, status, text = world.send_webhook(body)
    R.eq("A: el webhook firmado se acepta (200)", status, 200)
    inbox = q1(f"SELECT * FROM payments.pey_webhook_inbox WHERE webhook_id = {L(wid)}")
    R.check("A: el webhook quedo en la bandeja con transaccion, cobro, monto y intentId", inbox is not None and
            inbox["transaction_id"] == tx and inbox["charge_id"] == intent["pey_charge_id"]
            and inbox["paid_amount_cents"] == FIXED_DEPOSIT_CENTS and inbox["intent_ref"] == iid)
    paid = wait_intent_status(rid, {"PAID", "REVIEW_REQUIRED"}, 60)
    watcher.stop_flag = True
    watcher.join(timeout=3)
    R.note(f"A: estados del intent tras el webhook = {watcher.seen}")
    R.eq("A: el intent llega a PAID (worker antifraude real + B9)", paid and paid["status"], "PAID")
    if paid:
        R.eq("A: columnas de cobro: pey_transaction_id", paid["pey_transaction_id"], tx)
        R.eq("A: columnas de cobro: paid_amount_cents", paid["paid_amount_cents"], FIXED_DEPOSIT_CENTS)
        R.check("A: columnas de cobro: paid_at = datePaid del webhook", paid["paid_at"] is not None)
    inbox = q1(f"SELECT status, payment_intent_id, processed_at FROM payments.pey_webhook_inbox WHERE webhook_id = {L(wid)}")
    R.eq("A: bandeja PROCESSED y vinculada al intent", (inbox["status"], inbox["payment_intent_id"]), ("PROCESSED", iid))
    stages = q(f"SELECT stage, decision FROM payments.fraud_reviews WHERE payment_intent_id = {L(iid)} ORDER BY recorded_at")
    R.eq("A: evaluaciones antifraude PRE_QR y POST_WEBHOOK, ambas ALLOW (worker real)",
         [(r["stage"], r["decision"]) for r in stages], [("PRE_QR", "ALLOW"), ("POST_WEBHOOK", "ALLOW")])
    ledger = q(f"SELECT transaction_id, transaction_class, source, amount_cents, charge_id FROM payments.payment_transactions WHERE intent_id = {L(iid)}")
    R.eq("A: libro mayor: una transaccion PRIMARY por WEBHOOK con el monto exacto",
         [(r["transaction_id"], r["transaction_class"], r["source"], r["amount_cents"]) for r in ledger],
         [(tx, "PRIMARY", "WEBHOOK", FIXED_DEPOSIT_CENTS)])
    booked = wait_for(lambda: (lambda r: r if r["status"] == "BOOKED" else None)(request_row(rid)), 30)
    R.check("A: A5 confirma la solicitud: BOOKED con appointment_id", booked is not None and booked["appointment_id"] is not None,
            str(request_row(rid)["status"]))
    appt = None
    if booked and booked["appointment_id"]:
        appt = q1(f"SELECT id, status, patient_id, doctor_staff_id, scheduled_start, scheduled_end FROM agenda.appointments WHERE id = {L(booked['appointment_id'])}")
        R.check("A: la cita existe en Agenda (SCHEDULED) con paciente, medico y horario del hold", appt is not None
                and appt["status"] == "SCHEDULED" and appt["patient_id"] == world.patient
                and appt["doctor_staff_id"] == world.doctor
                and ts(appt["scheduled_start"]).replace(tzinfo=None) == req["start"])
        R.eq("A: el hold quedo CONSUMED", q1(f"SELECT status FROM agenda.slot_holds WHERE id = {L(req['hold'])}")["status"], "CONSUMED")
    R.eq("A: una sola cita para el paciente de prueba", count(f"SELECT 1 FROM agenda.appointments WHERE patient_id = {L(world.patient)}"), 1)
    conf = wait_for(lambda: count(f"SELECT 1 FROM automation.outbound_messages WHERE phone = {L(req['phone'])} AND body NOT LIKE '%FAKE-CODI-QR%'") >= 1, 20)
    R.check("A: el paciente recibe aviso de la cita confirmada (mensaje encolado)", bool(conf))

    # ---- (a) replay del mismo webhook-id
    before = {
        "ledger": count(f"SELECT 1 FROM payments.payment_transactions WHERE intent_id = {L(iid)}"),
        "fraud": count(f"SELECT 1 FROM payments.fraud_reviews WHERE payment_intent_id = {L(iid)}"),
        "inbox": count("SELECT 1 FROM payments.pey_webhook_inbox WHERE webhook_id LIKE 'msg_e2e_%'"),
        "appts": count(f"SELECT 1 FROM agenda.appointments WHERE patient_id = {L(world.patient)}"),
        "msgs": count(f"SELECT 1 FROM automation.outbound_messages WHERE phone = {L(req['phone'])}"),
    }
    _wid, status, text = world.send_webhook(body, webhook_id=wid)
    R.eq("A(a): replay del mismo webhook-id responde 200", status, 200)
    R.check("A(a): replay reconocido como REPLAY (idempotente)", "REPLAY" in text.upper() or "DUPLICATE" in text.upper())
    time.sleep(4)
    R.eq("A(a): replay no agrega filas a la bandeja", count("SELECT 1 FROM payments.pey_webhook_inbox WHERE webhook_id LIKE 'msg_e2e_%'"), before["inbox"])
    R.eq("A(a): replay no agrega al libro mayor", count(f"SELECT 1 FROM payments.payment_transactions WHERE intent_id = {L(iid)}"), before["ledger"])
    R.eq("A(a): replay no repite el antifraude", count(f"SELECT 1 FROM payments.fraud_reviews WHERE payment_intent_id = {L(iid)}"), before["fraud"])
    R.eq("A(a): replay no crea otra cita", count(f"SELECT 1 FROM agenda.appointments WHERE patient_id = {L(world.patient)}"), before["appts"])
    R.eq("A(a): replay no genera mensajes nuevos", count(f"SELECT 1 FROM automation.outbound_messages WHERE phone = {L(req['phone'])}"), before["msgs"])
    # Pey reintenta con OTRO webhook-id pero la misma transaccion: la bandeja la marca DUPLICATE
    wid_retry, status, text = world.send_webhook(body)
    R.eq("A(a): reintento de Pey con otro webhook-id y la misma transaccion responde 200", status, 200)
    row = q1(f"SELECT status, duplicate_of FROM payments.pey_webhook_inbox WHERE webhook_id = {L(wid_retry)}")
    R.check("A(a): la bandeja lo marca DUPLICATE de la fila original", row is not None and row["status"] == "DUPLICATE"
            and row["duplicate_of"] == wid, str(row))

    # ---- (b) segundo pago del mismo QR con otra transaccion
    tx2 = "01E2E" + uuid.uuid4().hex[:20].upper()
    wid2, status, _ = world.send_webhook(webhook_body(tx2, intent["pey_charge_id"], FIXED_DEPOSIT_CENTS, iid))
    R.eq("A(b): segundo pago (otra transaccion) se acepta en la bandeja", status, 200)
    processed = wait_for(lambda: (lambda r: r if r and r["status"] in ("PROCESSED", "FAILED") else None)(
        q1(f"SELECT status FROM payments.pey_webhook_inbox WHERE webhook_id = {L(wid2)}")), 30)
    R.check("A(b): el segundo pago se procesa", processed is not None)
    led = {r["transaction_id"]: r["transaction_class"] for r in q(f"SELECT transaction_id, transaction_class FROM payments.payment_transactions WHERE intent_id = {L(iid)}")}
    R.eq("A(b): ledger: el primero PRIMARY y el segundo DUPLICATE", led, {tx: "PRIMARY", tx2: "DUPLICATE"})
    cases = q(f"SELECT case_type, status, transaction_id FROM payments.payment_review_cases WHERE intent_id = {L(iid)}")
    R.check("A(b): se abre un caso de revision manual para el pago duplicado", any(c["transaction_id"] == tx2 for c in cases), str(cases))
    R.eq("A(b): el intent sigue PAID (no vuelve a avanzar)", intent_status(rid), "PAID")
    R.eq("A(b): sin segunda cita", count(f"SELECT 1 FROM agenda.appointments WHERE patient_id = {L(world.patient)}"), 1)
    R.eq("A(b): la solicitud sigue BOOKED con la misma cita", request_row(rid)["appointment_id"], booked["appointment_id"] if booked else None)
    ticket = wait_for(lambda: q1(f"SELECT id FROM cash.cash_tickets WHERE source = 'PEY' AND source_ref = {L(iid)}"), 15)
    R.gap("A: Cash registra el ticket PEY del anticipo cobrado", ticket is not None, "H4")
    R.gap("A(b): la clinica recibe una notificacion in-app del caso de pago duplicado",
          case_notified(iid, "DUPLICATE"), "H2")
    R.eq("A(b): no hubo segundo antifraude POST_WEBHOOK", count(f"SELECT 1 FROM payments.fraud_reviews WHERE payment_intent_id = {L(iid)} AND stage = 'POST_WEBHOOK'"), 1)


def scenario_b(world: World) -> None:
    R.section("B. Monto distinto: el webhook trae otro monto -> REVIEW_REQUIRED, nunca PAID")
    req = issue_intent(world, "B", 3, 11, WA_PHONE_PREFIX + "0002")
    rid, intent = req["request"], req["intent"]
    if not intent or intent["status"] != "ISSUED":
        R.check("B: intent ISSUED para el escenario", False, str(intent and intent["status"]))
        return
    iid = intent["id"]
    wrong = FIXED_DEPOSIT_CENTS - 1050     # $140.00 en vez de $150.50
    tx = "01E2E" + uuid.uuid4().hex[:20].upper()
    wid, status, _ = world.send_webhook(webhook_body(tx, intent["pey_charge_id"], wrong, iid))
    R.eq("B: webhook aceptado", status, 200)
    row = wait_intent_status(rid, {"REVIEW_REQUIRED", "PAID", "RISK_PENDING"}, 40)
    R.eq("B: el intent pasa a REVIEW_REQUIRED (no PAID)", row and row["status"], "REVIEW_REQUIRED")
    if row:
        R.gap("B: el intent en REVIEW_REQUIRED por conflicto duro guarda failure_reason (hoy queda NULL; solo lo lleva el caso)",
              row["failure_reason"] is not None, "H3", f"failure_reason={row['failure_reason']!r}")
        R.check("B: el intent NO guarda paid_at/paid_amount (no se confirmo nada)", row["paid_amount_cents"] is None or row["status"] != "PAID")
    led = q(f"SELECT transaction_id, amount_cents, transaction_class FROM payments.payment_transactions WHERE intent_id = {L(iid)}")
    R.check("B: el dinero recibido queda en el libro mayor con el monto real ($140.00)", len(led) == 1 and led[0]["amount_cents"] == wrong, str(led))
    cases = q(f"SELECT case_type, status FROM payments.payment_review_cases WHERE intent_id = {L(iid)}")
    R.check("B: caso de revision AMOUNT_MISMATCH abierto", any(c["case_type"] == "AMOUNT_MISMATCH" and c["status"] == "OPEN" for c in cases), str(cases))
    time.sleep(6)
    r = request_row(rid)
    verifying = wait_for(lambda: q1(f"SELECT 1 AS x FROM automation.outbound_messages WHERE phone = {L(req['phone'])} AND body LIKE 'Estamos verificando tu pago%'"), 20)
    R.check("B: Automation consume payment.codi.suspended y avisa al paciente que el pago esta en verificacion", verifying is not None)
    R.gap("B: la clinica recibe una notificacion in-app del caso de revision abierto (AMOUNT_MISMATCH)",
          case_notified(iid, "AMOUNT_MISMATCH"), "H2")
    R.eq("B: la solicitud NO se agenda: sigue AWAITING_PAYMENT (suspended solo avisa)", r["status"], "AWAITING_PAYMENT")
    R.eq("B: sin cita para esta solicitud", r["appointment_id"], None)
    R.eq("B: el hold sigue vivo (no se libera ni se consume)", q1(f"SELECT status FROM agenda.slot_holds WHERE id = {L(req['hold'])}")["status"], "ACTIVE")
    R.eq("B: no hubo antifraude POST_WEBHOOK (el monto se rechaza antes)", count(f"SELECT 1 FROM payments.fraud_reviews WHERE payment_intent_id = {L(iid)} AND stage = 'POST_WEBHOOK'"), 0)


def scenario_c_start(world: World, peylog: PeyLog) -> dict | None:
    R.section("C. UNKNOWN: Pey no responde al emitir -> UNKNOWN, sin reemision; un webhook con intentId lo resuelve")
    req = world.new_request(5, 12, WA_PHONE_PREFIX + "0003")
    rid = req["request"]
    try:
        stopped = run(["docker", "stop", "-t", "2", FAKEPEY_CONTAINER])
        if not R.eq("C: Pey simulado detenido (docker stop)", stopped.returncode, 0):
            return None
        status, _ = world.accept(rid)
        R.eq("C: el medico acepta (REST) aunque Pey este caido", status, 200)
        row = wait_intent_status(rid, {"UNKNOWN", "ISSUED", "ISSUE_FAILED", "REVIEW_REQUIRED"}, 40)
    finally:
        started = run(["docker", "start", FAKEPEY_CONTAINER])
        R.eq("C: Pey simulado vuelve a arrancar (docker start)", started.returncode, 0)
    if not row:
        R.check("C: el intent se crea", False)
        return None
    iid = row["id"]
    R.eq("C: el intent queda UNKNOWN (timeout/5xx jamas se trata como fallo ni se reemite)", row["status"], "UNKNOWN")
    R.eq("C: UNKNOWN sin pey_charge_id (no hay consulta por referencia en Pey)", row["pey_charge_id"], None)
    R.check("C: UNKNOWN conserva el monto y el intentId para correlacionar", row["amount_cents"] == FIXED_DEPOSIT_CENTS)
    time.sleep(3)  # el contenedor arranca; da tiempo a un eventual reintento erroneo
    r = request_row(rid)
    R.eq("C: la solicitud sigue AWAITING_PAYMENT (suspended no libera el hold)", r["status"], "AWAITING_PAYMENT")
    R.eq("C: el hold NO se libera", q1(f"SELECT status FROM agenda.slot_holds WHERE id = {L(req['hold'])}")["status"], "ACTIVE")
    R.eq("C: sin mensaje de QR al paciente (no hay QR)", count(f"SELECT 1 FROM automation.outbound_messages WHERE phone = {L(req['phone'])} AND body LIKE '%FAKE-CODI-QR%'"), 0)
    R.eq("C: Pey no registro ninguna emision para este intent (estaba caido)", len(peylog.posts_for(iid)), 0)
    req.update({"intent": row})
    return req


def scenario_c_finish(world: World, req: dict, peylog: PeyLog) -> None:
    rid, iid = req["request"], req["intent"]["id"]
    R.eq("C: tras reiniciar Pey y esperar un ciclo de jobs sigue UNKNOWN", intent_status(rid), "UNKNOWN")
    R.eq("C: NO hay reemision: 0 llamadas POST /codi/qr para este intent", len(peylog.posts_for(iid)), 0)
    charge = "E2E-CHG-" + uuid.uuid4().hex[:12]
    tx = "01E2E" + uuid.uuid4().hex[:20].upper()
    wid, status, _ = world.send_webhook(webhook_body(tx, charge, FIXED_DEPOSIT_CENTS, iid))
    R.eq("C: webhook con metadata.intentId aceptado", status, 200)
    row = wait_intent_status(rid, {"PAID", "REVIEW_REQUIRED"}, 60)
    R.eq("C: el webhook resuelve el UNKNOWN: vincula el cobro y llega a PAID", row and row["status"], "PAID")
    if row:
        R.eq("C: el intent guarda el pey_charge_id que trajo el webhook", row["pey_charge_id"], charge)
        R.eq("C: pey_transaction_id", row["pey_transaction_id"], tx)
    booked = wait_for(lambda: (lambda r: r if r["status"] == "BOOKED" else None)(request_row(rid)), 30)
    R.check("C: la solicitud termina BOOKED con cita", booked is not None and booked["appointment_id"] is not None)
    R.eq("C: aun tras el pago NO hubo reemision en Pey", len(peylog.posts_for(iid)), 0)


def scenario_d_start(world: World) -> dict | None:
    R.section("D. QR vencido: B12 expira y cierra el intent; Automation libera el hold")
    req = issue_intent(world, "D", 4, 13, WA_PHONE_PREFIX + "0004")
    intent = req["intent"]
    if not intent or intent["status"] != "ISSUED":
        R.check("D: intent ISSUED para el escenario", False, str(intent and intent["status"]))
        return None
    iid = intent["id"]
    # Baja el reloj del intent: vencio hace 10 min (la gracia de B12 es 120 s).
    ex(f"UPDATE payments.payment_intents SET expires_at = now() - interval '10 minutes' WHERE id = {L(iid)} AND status = 'ISSUED'")
    req["backdated_at"] = time.time()
    return req


def scenario_d_expire(req: dict) -> None:
    rid, iid = req["request"], req["intent"]["id"]
    row = wait_intent_status(rid, {"EXPIRED", "CLOSED", "PAID", "REVIEW_REQUIRED"}, JOB_INTERVAL + 60)
    R.eq("D: el job B12 lleva ISSUED -> EXPIRED (getCharge sin pagos)", row and row["status"], "EXPIRED")
    if row and row["status"] == "EXPIRED":
        # Para no esperar 5 min reales de close-after, se envejece la fila (updated_at) como lo haria el paso del tiempo.
        ex(f"UPDATE payments.payment_intents SET updated_at = now() - interval '10 minutes' WHERE id = {L(iid)} AND status = 'EXPIRED'")
        closed = wait_intent_status(rid, {"CLOSED", "PAID", "REVIEW_REQUIRED"}, JOB_INTERVAL + 60)
        R.eq("D: el job B12 cierra EXPIRED -> CLOSED (libera el indice de intent vivo)", closed and closed["status"], "CLOSED")
        failed = wait_for(lambda: (lambda r: r if r["status"] == "PAYMENT_FAILED" else None)(request_row(rid)), 30)
        R.check("D: Automation consume payment.codi.failed: solicitud PAYMENT_FAILED", failed is not None, request_row(rid)["status"])
        hold = q1(f"SELECT status FROM agenda.slot_holds WHERE id = {L(req['hold'])}")
        R.check("D: Automation libera el hold de Agenda", hold is None or hold["status"] in ("RELEASED", "EXPIRED"), str(hold))
        notice = wait_for(lambda: q1(f"SELECT body FROM automation.outbound_messages WHERE phone = {L(req['phone'])} "
                                     f"AND created_at > (now() AT TIME ZONE 'UTC') - interval '10 minutes' AND body NOT LIKE '%FAKE-CODI-QR%' "
                                     f"AND body ILIKE '%pago%' ORDER BY created_at DESC LIMIT 1"), 20)
        R.check("D: el paciente recibe aviso del pago vencido (mensaje encolado)", notice is not None)
        R.eq("D: sin cita para la solicitud vencida", request_row(rid)["appointment_id"], None)
    # no hubo cobro: ningun registro en el libro mayor
    R.eq("D: sin transacciones en el libro mayor", count(f"SELECT 1 FROM payments.payment_transactions WHERE intent_id = {L(iid)}"), 0)


def scenario_e(world: World) -> None:
    R.section("E. Firma invalida / cabeceras / marca de tiempo: 4xx y nada en la bandeja")
    before = count("SELECT 1 FROM payments.pey_webhook_inbox")
    body = webhook_body("01E2ESIGNATURE0000000001", "FAKEQR99999999", FIXED_DEPOSIT_CENTS, uid())
    wid, status, _ = world.send_webhook(body, key=b"clave-equivocada-0123456789abcdef")
    R.eq("E: firma de otra clave -> 401", status, 401)
    wid2, status, _ = world.send_webhook(body, sign=False)
    R.eq("E: firma mal formada -> 401", status, 401)
    wid3, status, _ = world.send_webhook(body, timestamp=int(time.time()) - 3600)
    R.eq("E: marca de tiempo vencida (replay viejo) -> 401", status, 401)
    wid4, status, _ = world.send_webhook(body, headers=False)
    R.eq("E: sin cabeceras de webhook -> 400", status, 400)
    # un cuerpo alterado despues de firmar
    signed_wid, signed_ts = "msg_e2e_" + uuid.uuid4().hex[:12], str(int(time.time()))
    digest = hmac.new(world.webhook_key, f"{signed_wid}.{signed_ts}.".encode() + body.encode(), hashlib.sha256).digest()
    tampered = body.replace(str(pesos_text(FIXED_DEPOSIT_CENTS)), "1")
    status, _ = http("POST", BASE + world.webhook_path, tampered.encode(), {"Content-Type": "application/json", "webhook-id": signed_wid,
                     "webhook-timestamp": signed_ts, "webhook-signature": "v1," + base64.b64encode(digest).decode()})
    R.eq("E: cuerpo alterado tras firmar -> 401", status, 401)
    time.sleep(1)
    R.eq("E: nada se guardo en la bandeja", count("SELECT 1 FROM payments.pey_webhook_inbox"), before)
    R.eq("E: ninguno de los webhook-id rechazados esta en la bandeja", count(
        f"SELECT 1 FROM payments.pey_webhook_inbox WHERE webhook_id IN ({L(wid)}, {L(wid2)}, {L(wid3)}, {L(wid4)}, {L(signed_wid)})"), 0)


def scenario_f(world: World) -> None:
    R.section("F. Prueba de conexión de solo lectura al Pey simulado")
    probe, _ = world.settings("POST", "/test-connection")
    R.check("F: el 404 de una transacción inexistente confirma la API key", probe.get("status") == "OK")
    settings, _ = world.settings()
    R.check("F: la clínica guarda la verificación de conexión", bool(settings.get("connectionVerifiedAt")))


def scenario_g(first: World, second: World, peylog: PeyLog) -> dict | None:
    R.section("G. Dos clínicas emiten con claves distintas")
    R.check("G: clínicas y rutas de webhook distintas",
            first.clinic != second.clinic and first.webhook_path != second.webhook_path)
    intent_b = None
    for world, phone_suffix in ((first, "0007"), (second, "0008")):
        req = issue_intent(world, f"G/{world.label}", 6, 10, WA_PHONE_PREFIX + phone_suffix)
        intent = req["intent"]
        R.eq(f"G: el intent de {world.label} queda ISSUED", intent and intent["status"], "ISSUED")
        if intent:
            R.eq(f"G: el intent pertenece a la clínica {world.label}", intent["clinic_id"], world.clinic)
            R.eq(f"G: exactamente un POST con la huella de {world.label}",
                 [post["key_hint"] for post in peylog.posts_for(intent["id"])], [world.api_key[-4:]])
            if intent["status"] == "ISSUED":
                adopted = wait_for(lambda: request_row(req["request"])["active_intent_id"] == intent["id"], 20)
                R.check(f"G: Automation adopta el intent de {world.label}", bool(adopted))
            if world is second and intent["status"] == "ISSUED":
                intent_b = intent
    return intent_b


def scenario_h(first: World, second: World, intent_b: dict | None) -> None:
    R.section("H. El webhook de A no puede liquidar un intent de B")
    if intent_b is None:
        req = issue_intent(second, "H/B", 7, 10, WA_PHONE_PREFIX + "0008")
        intent_b = req["intent"]
    if not R.check("H: hay un intent ISSUED de B", bool(intent_b and intent_b["status"] == "ISSUED"
                                                       and intent_b["clinic_id"] == second.clinic)):
        return
    iid = intent_b["id"]
    request_id = intent_b["appointment_request_id"]
    adopted = wait_for(lambda: request_row(request_id)["active_intent_id"] == iid, 20)
    R.check("H: Automation adoptó el intent de B antes del webhook", bool(adopted))
    tx = "01E2E" + uuid.uuid4().hex[:20].upper()
    body = webhook_body(tx, intent_b["pey_charge_id"], FIXED_DEPOSIT_CENTS, iid)
    wid, status, _ = send_webhook(second.webhook_path, first.webhook_key, body)
    R.eq("H: firma de A en la URL de B devuelve 401", status, 401)
    R.eq("H: la firma rechazada queda fuera de la bandeja", count(
        f"SELECT 1 FROM payments.pey_webhook_inbox WHERE webhook_id = {L(wid)}"), 0)

    wid, status, _ = first.send_webhook(body)
    R.eq("H: la URL de A acepta su firma y encola para validar el intent", status, 200)
    mismatch = wait_for(lambda: q1(
        f"SELECT clinic_id, last_error FROM payments.pey_webhook_inbox WHERE webhook_id = {L(wid)} "
        "AND (last_error IS NOT NULL OR status = 'PROCESSED')"), 30)
    R.eq("H: la bandeja atribuye la entrega a A", mismatch and mismatch["clinic_id"], first.clinic)
    R.eq("H: el procesamiento rechaza el intent ajeno", mismatch and mismatch["last_error"], "CLINIC_MISMATCH")
    state = q1(f"SELECT status, paid_at, paid_amount_cents FROM payments.payment_intents WHERE id = {L(iid)}")
    R.check("H: el intent de B conserva el pago sin liquidar",
            state is not None and state["status"] not in {"PAID", "RISK_PENDING"}
            and state["paid_at"] is None and state["paid_amount_cents"] is None)
    R.eq("H: sin transacción de libro mayor en B",
         count(f"SELECT 1 FROM payments.payment_transactions WHERE intent_id = {L(iid)}"), 0)
    R.eq("H: sin evaluación POST_WEBHOOK en B", count(
        f"SELECT 1 FROM payments.fraud_reviews WHERE payment_intent_id = {L(iid)} AND stage = 'POST_WEBHOOK'"), 0)
    R.eq("H: sin cita para el intent de B", request_row(request_id)["appointment_id"], None)


def scenario_i(world: World) -> None:
    R.section("I. Clave de URL desconocida")
    unknown_path = f"{WEBHOOK_PATH}/{secrets.token_urlsafe(32)}"
    body = webhook_body("01E2EUNKNOWNHOOKKEY000001", "FAKEQR99999999", FIXED_DEPOSIT_CENTS, uid())
    wid, status, _ = send_webhook(unknown_path, world.webhook_key, body)
    R.eq("I: una ruta desconocida devuelve 404", status, 404)
    R.eq("I: el webhook queda fuera de la bandeja", count(
        f"SELECT 1 FROM payments.pey_webhook_inbox WHERE webhook_id = {L(wid)}"), 0)


def scenario_j(world: World, peylog: PeyLog) -> None:
    R.section("J. Emisión con clínica sin credenciales")
    world.claim_settings()
    world.clear_settings()
    settings, _ = world.settings()
    R.check("J: B carece de API key y secreto",
            settings.get("hasApiKey") is False and settings.get("hasWebhookSecret") is False)
    # Estado inconsistente (solo alcanzable con datos manuales): cuenta activa sin credenciales. Sin cuenta alguna,
    # Automation no cobra anticipo y la emision nunca se intenta.
    world.ensure_bank()
    ex(f"INSERT INTO payments.clinic_pey_accounts (clinic_id, pey_account_ref, cash_bank_account_id, active) "
       f"VALUES ({L(world.clinic)}, {L(world.account_ref)}, {L(world.bank)}, TRUE)")
    req = world.new_request(8, 10, WA_PHONE_PREFIX + "0010")
    rid = req["request"]
    status, _ = world.accept(rid)
    R.eq("J: Automation acepta la solicitud", status, 200)
    intent = wait_intent_status(rid, {"ISSUE_FAILED", "UNKNOWN", "ISSUED", "REVIEW_REQUIRED"}, 40)
    R.eq("J: la emisión termina en ISSUE_FAILED", intent and intent["status"], "ISSUE_FAILED")
    if intent:
        R.check("J: no se generó cargo ni se llamó a Pey",
                intent["pey_charge_id"] is None and not peylog.posts_for(intent["id"]))
        R.eq("J: el fallo indica falta de configuración", intent["failure_reason"], "PEY_ACCOUNT_NOT_CONFIGURED")
    failed = wait_for(lambda: request_row(rid)["status"] == "PAYMENT_FAILED", 30)
    R.check("J: Automation recibe el fallo de emisión", bool(failed))


def scenario_k(worlds: list[World], log_since: str) -> None:
    R.section("K. Los secretos solo entran por la API y se almacenan cifrados")
    secrets_in_use = {secret for world in worlds for secret in
                      (world.api_key, world.webhook_secret, world.webhook_secret.removeprefix("whsec_"))}
    for world in worlds:
        view, raw = world.settings()
        R.check(f"K: GET settings de {world.label} solo devuelve los campos públicos",
                isinstance(view, dict) and set(view) == SETTINGS_FIELDS
                and not any(secret in raw for secret in secrets_in_use))
        R.check(f"K: GET settings de {world.label} confirma ambos secretos y muestra la huella",
                view.get("hasApiKey") is True and view.get("hasWebhookSecret") is True
                and view.get("apiKeyHint") == "****" + world.api_key[-4:])
        row = q1(f"SELECT api_key_enc, webhook_secret_enc, to_jsonb(c)::text AS contents "
                 f"FROM payments.clinic_pey_credentials c WHERE clinic_id = {L(world.clinic)}")
        R.check(f"K: ambas columnas de {world.label} tienen cifrado ENC_GCM_V2",
                row is not None and all(isinstance(value, str) and value.startswith("ENC_GCM_V2:")
                                        for value in (row["api_key_enc"], row["webhook_secret_enc"])))
        R.check(f"K: ninguna columna de {world.label} guarda los secretos en claro",
                row is not None and not any(secret in row["contents"] for secret in secrets_in_use))
    log = backend_logs(log_since)
    R.check("K: el backend no escribió claves ni secretos de prueba en los logs",
            not any(secret in log for secret in secrets_in_use))


# ----------------------------------------------------------------------------------------------- principal

def preflight() -> None:
    R.section("0. Precondiciones del stack")
    containers = (PG_CONTAINER, RMQ_CONTAINER, FAKEPEY_CONTAINER, BACKEND_CONTAINER, "clinerya-impl-antifraud-worker-1")
    if not all(container.startswith("clinerya-impl-") for container in containers):
        raise RuntimeError("usa los contenedores clinerya-impl de stack-pc")
    for container in containers:
        info = run(["docker", "inspect", "--format",
                    '{{.State.Running}} {{index .Config.Labels "com.docker.compose.project.config_files"}}', container])
        running, _, configs = info.stdout.strip().partition(" ")
        expected = (STACK_DIR / "compose.yml").resolve()
        matches = any(pathlib.Path(config).resolve() == expected for config in configs.split(",") if config)
        R.check(f"{container} en ejecución desde el compose de stack-pc", info.returncode == 0 and running == "true" and matches)
    if R.failed:
        raise RuntimeError("stack-pc incompleto o se usó otro archivo Compose")
    if not q1(f"SELECT 1 AS ok WHERE current_database() = {L(PG_DB)}"):
        raise RuntimeError("no se pudo comprobar la base dedicada del E2E")
    stats = queue_stats()
    for queue in ("payments.request.resolved", "payments.fraud.assessment.completed", "payments.fraud.assessment.requested",
                  "automation.payment.codi.issued", "automation.payment.codi.confirmed", "payments.retry.requested"):
        R.check(f"cola {queue} con consumidor", stats.get(queue, (0, 0))[1] >= 1, str(stats.get(queue)))
    R.check("los dos secretos ficticios están disponibles", test_webhook_secret("A") != test_webhook_secret("B"))
    R.check("el log del Pey simulado está disponible", FAKE_PEY_LOG.is_file())
    if R.failed:
        raise RuntimeError("faltan precondiciones del E2E")


def check_transverse(dlq_before: dict, log_since: str) -> None:
    R.section("Efectos transversales")

    def pending_messages():
        return {key: stats[0] for key, stats in queue_stats().items() if not key.endswith(".dlq")
                and stats[0] > 0 and key.startswith(("payments.", "automation.", "cash.", "accounting."))}

    R.check("las colas de pagos y sus consumidores quedaron drenadas",
            bool(wait_for(lambda: not pending_messages(), 30, 2)))
    grown = {key: (dlq_before.get(key, 0), depth) for key, depth in dlq_depth().items()
             if depth > dlq_before.get(key, 0)}
    R.check("ninguna DLQ de RabbitMQ creció durante la corrida", not grown, str(grown))
    log = backend_logs(log_since)
    errors = sum(" ERROR " in line and ("payments" in line.lower() or "automation" in line.lower())
                 for line in log.splitlines())
    R.check("el backend no registró ERROR de Payments/Automation durante la corrida", errors == 0, f"líneas={errors}")
    R.check("el backend no escribió el texto del QR en sus logs", "FAKE-CODI-QR" not in log)
    R.gap("el backend no escribió teléfonos de prueba en sus logs", WA_PHONE_PREFIX not in log, "H1")


def main() -> int:
    global R
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--keep", action="store_true", help="conserva los datos sembrados al terminar")
    parser.add_argument("--only", default="A,B,C,D,E,F,G,H,I,J,K", help="escenarios separados por comas, p. ej. G,H,J")
    parser.add_argument("--skip-cleanup-start", action="store_true", help="omite la limpieza inicial de solicitudes")
    parser.add_argument("--strict", action="store_true", help="reporta toda regresión como FAIL")
    parser.add_argument("-v", "--verbose", action="store_true")
    args = parser.parse_args()
    only = {s.strip().upper() for s in args.only.split(",")}
    if only - set("ABCDEFGHIJK"):
        parser.error("--only admite una lista de escenarios de A a K")
    R = Report(args.verbose)
    R.strict = args.strict

    log_since = dt.datetime.now(dt.timezone.utc).isoformat()
    run_started = None
    worlds = []
    try:
        preflight()
        run_started = db_now()
        peylog = PeyLog()
        if not args.skip_cleanup_start:
            cleanup_flow(run_started)
        dlq_before = dlq_depth()
        first = World("A", login(LOGIN_EMAIL, LOGIN_PASSWORD))
        worlds.append(first)
        first.seed_fixed()
        first.configure_pey()

        if "E" in only:
            scenario_e(first)
        if "A" in only:
            scenario_a(first, peylog)
        if "B" in only:
            scenario_b(first)
        c_req = scenario_c_start(first, peylog) if "C" in only else None
        d_req = scenario_d_start(first) if "D" in only else None
        if d_req:
            scenario_d_expire(d_req)
        elif c_req:
            time.sleep(JOB_INTERVAL + 15)
        if c_req:
            scenario_c_finish(first, c_req, peylog)
        if "F" in only:
            scenario_f(first)
        if "I" in only:
            scenario_i(first)
        if only & {"G", "H", "J", "K"}:
            second = World("B", second_clinic_session())
            worlds.append(second)
            second.seed_fixed()
            # B debe probar el fallo de emisión antes de que se instalen sus credenciales.
            if "J" in only:
                scenario_j(second, peylog)
            if only & {"G", "H", "K"}:
                second.configure_pey()
            intent_b = scenario_g(first, second, peylog) if "G" in only else None
            if "H" in only:
                scenario_h(first, second, intent_b)
        check_transverse(dlq_before, log_since)
        if "K" in only:
            scenario_k(worlds, log_since)
    except RuntimeError as error:
        R.check("la corrida terminó sus escenarios", False, str(error))
    except Exception as error:
        R.check("la corrida terminó sus escenarios", False, type(error).__name__)
    finally:
        if run_started is not None and not args.keep:
            try:
                cleanup_flow(run_started)
                for world in worlds:
                    world.cleanup_fixtures()
                print("\n  limpieza: se borraron las operaciones de prueba", flush=True)
            except Exception as error:
                R.check("limpieza de los datos de prueba", False, type(error).__name__)
    print(f"\nRESULTADO: {R.passed} PASS, {R.failed} FAIL, {len(R.gaps)} HUECOS conocidos", flush=True)
    for gap in R.gaps:
        print(f"  ~ {gap}")
    for name in R.failures:
        print(f"  - {name}")
    return 0 if R.failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
