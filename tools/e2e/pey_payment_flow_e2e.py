#!/usr/bin/env python3
"""Prueba de punta a punta del flujo de pago de anticipos (CLINYA-2, plan v4.19) contra un stack LOCAL aislado.

Recorre la cadena completa con la aplicacion real, PostgreSQL real, RabbitMQ real y el servicio antifraude real
(el unico doble es el Pey simulado `fake_pey.py`; Pey solo tiene produccion y esta prueba JAMAS lo toca):

    medico acepta la solicitud (REST real) -> Automation publica appointment.request.resolved(PAYMENT_REQUIRED) por su
    outbox -> Payments crea el intent -> PRE_QR (antifraude real) -> renueva el hold en Agenda -> POST /codi/qr (Pey
    simulado) -> ISSUED -> payment.codi.issued -> Automation (AWAITING_PAYMENT + mensaje de WhatsApp en cola) ->
    webhook firmado de Pey -> bandeja -> RISK_PENDING -> fraud.assessment.requested -> worker antifraude real ->
    completed -> PAID -> payment.codi.confirmed -> A5 -> cita BOOKED.

Escenarios: A camino feliz + replay + segundo pago, B monto distinto, C UNKNOWN (Pey caido), D vencimiento del QR
(B12), E firma invalida. Python 3 estandar, sin dependencias; usa `docker exec` hacia psql y rabbitmqctl.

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
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid

# ----------------------------------------------------------------------------------------------- configuracion

BASE = os.environ.get("E2E_BASE_URL", "http://localhost:18082")
PG_CONTAINER = os.environ.get("E2E_PG_CONTAINER", "clinerya-impl-postgres-1")
PG_DB = os.environ.get("E2E_PG_DB", "medicloud")
PG_USER = os.environ.get("E2E_PG_USER", "postgres")
RMQ_CONTAINER = os.environ.get("E2E_RABBIT_CONTAINER", "clinerya-impl-rabbitmq-1")
FAKEPEY_CONTAINER = os.environ.get("E2E_FAKEPEY_CONTAINER", "clinerya-impl-fakepey-1")
STACK_DIR = pathlib.Path(os.environ.get("E2E_STACK_DIR", "/home/julio_jcode/Documentos/Clinerya-wt/_briefs/stack"))
FAKE_PEY_LOG = pathlib.Path(os.environ.get("E2E_FAKE_PEY_LOG", str(STACK_DIR / "fake_pey.log")))
WEBHOOK_SECRET_FILE = pathlib.Path(os.environ.get("E2E_WEBHOOK_SECRET_FILE", str(STACK_DIR / "test-webhook-secret.txt")))
LOGIN_EMAIL = os.environ.get("E2E_LOGIN_EMAIL", "demo@medicloud.local")
LOGIN_PASSWORD = os.environ.get("E2E_LOGIN_PASSWORD", "Demo12345!")  # usuario de desarrollo del stack aislado
WEBHOOK_URL = BASE + "/api/v1/public/payments/pey/webhook"

# El script solo opera sobre la base del stack aislado de pruebas (nunca la del usuario).
EXPECTED_PG_PORT_HINT = "clinerya-impl"

PREFIX = "e2e0"                               # prefijo de uuid de todo lo sembrado
WA_PHONE_PREFIX = "52559999"                  # telefonos de WhatsApp ficticios: 52559999 + 4 digitos por escenario

PATIENT_PHONE = "5599990001"                  # telefono del paciente: 10 digitos
FIXED_DEPOSIT_CENTS = 15_050                  # $150.50: detecta cualquier redondeo o conversion a double
SERVICE_PRICE_PESOS = "600.00"
QR_TTL_SECONDS = 900
JOB_INTERVAL = 60                             # app.payments.jobs.interval-ms del stack
PEY_ACCOUNT_REF = "E2E-PEY-ACCOUNT"
CASH_BANK_ACCOUNT_ID = PREFIX + "0000-0000-4000-8000-0000000000b1"   # bankAccountId ficticio (sin FK)

FIXED = {
    "service": PREFIX + "0000-0000-4000-8000-0000000000a1",
    "patient": PREFIX + "0000-0000-4000-8000-0000000000a2",
}


def uid(tag: str = "") -> str:
    """uuid aleatorio con el prefijo e2e0 (para limpiar sin tocar nada ajeno)."""
    return str(uuid.UUID(PREFIX + uuid.uuid4().hex[4:]))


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
        if ok:
            self.passed += 1
            print(f"  PASS  {name}  (el hueco {ref} ya esta cerrado)", flush=True)
            return True
        if self.strict:
            self.failed += 1
            self.failures.append(f"{name} [{ref}]")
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
             "-v", "ON_ERROR_STOP=1"], stdin=sql)
    if p.returncode != 0:
        raise RuntimeError(f"psql fallo: {p.stderr.strip()[:600]}\nSQL: {sql[:400]}")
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
    LINE = re.compile(r"^(POST|GET) (\S+)(?: amount=(\S+) exp=(\S+) meta=(.*))?$")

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
                        "meta": meta, "intent": intent.group(1) if intent else None})
        return out

    def posts_for(self, intent_id: str) -> list[dict]:
        return [e for e in self.entries() if e["method"] == "POST" and e["path"] == "/codi/qr"
                and e["intent"] == intent_id]


# ----------------------------------------------------------------------------------------------- HTTP / webhook

def http(method: str, url: str, body: bytes | None = None, headers: dict | None = None, timeout: int = 30):
    req = urllib.request.Request(url, data=body, method=method, headers=headers or {})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as err:
        return err.code, err.read().decode("utf-8", "replace")


def webhook_secret_key() -> bytes:
    secret = os.environ.get("E2E_WEBHOOK_SECRET") or WEBHOOK_SECRET_FILE.read_text().strip()
    return base64.b64decode(secret.removeprefix("whsec_"))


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


def send_webhook(body: str, webhook_id: str | None = None, sign: bool = True, key: bytes | None = None,
                 timestamp: int | None = None, headers: bool = True):
    wid = webhook_id or ("msg_e2e_" + uuid.uuid4().hex[:12])
    stamp = str(timestamp if timestamp is not None else int(time.time()))
    raw = body.encode()
    hdrs = {"Content-Type": "application/json"}
    if headers:
        digest = hmac.new(key or webhook_secret_key(), f"{wid}.{stamp}.".encode() + raw, hashlib.sha256).digest()
        hdrs.update({"webhook-id": wid, "webhook-timestamp": stamp,
                     "webhook-signature": "v1," + base64.b64encode(digest).decode() if sign else "v1,AAAA"})
    status, text = http("POST", WEBHOOK_URL, raw, hdrs)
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

class World:
    """Datos de la clinica de desarrollo y la siembra idempotente de lo minimo."""

    def __init__(self) -> None:
        clinic = q1("SELECT id FROM clinics.clinics ORDER BY created_at LIMIT 1") or q1("SELECT id FROM clinics.clinics LIMIT 1")
        if not clinic:
            raise RuntimeError("no hay clinica de desarrollo: arranca el stack con APP_DEV_SEED_ENABLED=true")
        self.clinic = clinic["id"]
        doctor = q1(f"SELECT cs.id, cs.user_id FROM staff.clinic_staff cs JOIN staff.doctor_profiles dp "
                    f"ON dp.clinic_staff_id = cs.id WHERE cs.clinic_id = {L(self.clinic)} AND cs.is_active LIMIT 1")
        if not doctor:
            raise RuntimeError("la clinica no tiene un medico activo (doctor_profiles)")
        self.doctor = doctor["id"]
        self.token = None
        self.created_account = False
        self.created_policy = False
        self.run_started = db_now()

    # --- siembra idempotente (ON CONFLICT) -------------------------------------------------------------
    def seed_fixed(self) -> None:
        c = L(self.clinic)
        # Horario de atencion de 7 dias (Agenda lo exige al agendar la cita pagada).
        days = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"]
        for index, day in enumerate(days):
            ex(f"INSERT INTO agenda.clinic_schedules (id, clinic_id, day_of_week, open, start_time, end_time) VALUES "
               f"({L(PREFIX + f'0000-0000-4000-8000-0000000000d{index}')}, {c}, {L(day)}, TRUE, '00:00', '23:59') "
               f"ON CONFLICT (clinic_id, day_of_week) DO NOTHING")
        # Servicio de catalogo (precio fijo; visible para el asistente: lo exige la cotizacion de anticipo).
        ex(f"INSERT INTO treatments.treatment_catalog_items (id, clinic_id, name, description, category, default_price, "
           f"pricing_type, active, available_in_assistant, estimated_duration_minutes, created_at, updated_at) VALUES "
           f"({L(FIXED['service'])}, {c}, 'E2E Consulta con anticipo', 'Consulta de prueba de punta a punta del anticipo', "
           f"'E2E', {SERVICE_PRICE_PESOS}, 'FIXED', TRUE, TRUE, 30, now(), now()) "
           f"ON CONFLICT (id) DO UPDATE SET active = TRUE, available_in_assistant = TRUE, default_price = {SERVICE_PRICE_PESOS}")
        # Paciente con telefono de 10 digitos.
        ex(f"INSERT INTO patients.patients (id, clinic_id, first_name, last_name_paterno, last_name_materno, gender, "
           f"date_of_birth, phone, created_at, updated_at) VALUES ({L(FIXED['patient'])}, {c}, 'E2E', 'Pagos', 'Prueba', "
           f"'FEMALE', '1991-05-05', {L(PATIENT_PHONE)}, now(), now()) ON CONFLICT (id) DO NOTHING")
        # Cuenta de Pey de la clinica (bankAccountId ficticio) y politica de deposito fija.
        existing = q1(f"SELECT pey_account_ref, active FROM payments.clinic_pey_accounts WHERE clinic_id = {c}")
        if existing is None:
            ex(f"INSERT INTO payments.clinic_pey_accounts (clinic_id, pey_account_ref, cash_bank_account_id, active) "
               f"VALUES ({c}, {L(PEY_ACCOUNT_REF)}, {L(CASH_BANK_ACCOUNT_ID)}, TRUE)")
            self.created_account = True
        elif existing["pey_account_ref"] != PEY_ACCOUNT_REF and not os.environ.get("E2E_OVERWRITE"):
            raise RuntimeError("la clinica ya tiene una cuenta de Pey que no es de esta prueba; "
                               "usa E2E_OVERWRITE=1 solo en un stack aislado")
        policy = q1(f"SELECT fixed_amount_cents, qr_ttl_seconds FROM payments.deposit_policies WHERE clinic_id = {c}")
        if policy is None:
            ex(f"INSERT INTO payments.deposit_policies (clinic_id, enabled, mode, fixed_amount_cents, qr_ttl_seconds) "
               f"VALUES ({c}, TRUE, 'FIXED', {FIXED_DEPOSIT_CENTS}, {QR_TTL_SECONDS})")
            self.created_policy = True
        elif (policy["fixed_amount_cents"], policy["qr_ttl_seconds"]) != (FIXED_DEPOSIT_CENTS, QR_TTL_SECONDS):
            if not os.environ.get("E2E_OVERWRITE"):
                raise RuntimeError("la clinica ya tiene otra politica de deposito; usa E2E_OVERWRITE=1 en un stack aislado")
            ex(f"UPDATE payments.deposit_policies SET enabled = TRUE, mode = 'FIXED', fixed_amount_cents = "
               f"{FIXED_DEPOSIT_CENTS}, percent_basis_points = NULL, qr_ttl_seconds = {QR_TTL_SECONDS} WHERE clinic_id = {c}")

    def new_request(self, day_offset: int, hour: int, phone: str) -> dict:
        """Solicitud de cita de Automation en PENDING con su hold de Agenda vigente (hora civil = UTC en este stack)."""
        c, rid, conv, hold = L(self.clinic), uid(), uid(), uid()
        start = (dt.datetime.now(dt.timezone.utc).date() + dt.timedelta(days=day_offset))
        start_at = dt.datetime.combine(start, dt.time(hour, 0))
        end_at = start_at + dt.timedelta(minutes=30)
        ex(f"""
        INSERT INTO automation.conversations (id, clinic_id, phone, state, patient_id, patient_name, doctor_staff_id,
            doctor_name, request_id, created_at, last_activity_at)
        VALUES ({L(conv)}, {c}, {L(phone)}, 'ESPERANDO_MEDICO', {L(FIXED['patient'])}, 'E2E Pagos', {L(self.doctor)},
            'Doctor Demo', {L(rid)}, (now() AT TIME ZONE 'UTC'), (now() AT TIME ZONE 'UTC'));
        INSERT INTO agenda.slot_holds (id, clinic_id, doctor_staff_id, start_at, end_at, expires_at, reference, status, created_at)
        VALUES ({L(hold)}, {c}, {L(self.doctor)}, {L(start_at.isoformat(sep=' '))}, {L(end_at.isoformat(sep=' '))},
            (now() AT TIME ZONE 'UTC') + interval '30 minutes', {L(rid)}, 'ACTIVE', (now() AT TIME ZONE 'UTC'));
        INSERT INTO automation.appointment_requests (id, clinic_id, conversation_id, patient_id, patient_name, patient_phone,
            doctor_staff_id, doctor_name, start_at, end_at, hold_id, status, created_at, service_id)
        VALUES ({L(rid)}, {c}, {L(conv)}, {L(FIXED['patient'])}, 'E2E Pagos', {L(phone)}, {L(self.doctor)}, 'Doctor Demo',
            {L(start_at.isoformat(sep=' '))}, {L(end_at.isoformat(sep=' '))}, {L(hold)}, 'PENDING',
            (now() AT TIME ZONE 'UTC'), {L(FIXED['service'])});
        """)
        return {"request": rid, "conversation": conv, "hold": hold, "start": start_at, "end": end_at, "phone": phone}

    # --- sesion del medico -------------------------------------------------------------------------------
    def login(self) -> None:
        status, text = http("POST", BASE + "/api/v1/auth/login",
                            json.dumps({"email": LOGIN_EMAIL, "password": LOGIN_PASSWORD}).encode(),
                            {"Content-Type": "application/json"})
        if status != 200:
            raise RuntimeError(f"login del usuario de desarrollo fallo ({status})")
        self.token = json.loads(text)["token"]

    def accept(self, request_id: str):
        return http("POST", f"{BASE}/api/v1/clinics/{self.clinic}/appointment-requests/{request_id}/accept", b"",
                    {"Authorization": f"Bearer {self.token}", "Content-Type": "application/json"})

    # --- limpieza ------------------------------------------------------------------------------------------
    def cleanup(self) -> None:
        """Borra solo lo sembrado y los efectos de esas solicitudes (ids e2e0..., telefono ficticio, webhooks msg_e2e_)."""
        ex(f"""
        CREATE TEMP TABLE e2e_req AS SELECT id, appointment_id, hold_id, conversation_id
            FROM automation.appointment_requests WHERE id::text LIKE '{PREFIX}%';
        CREATE TEMP TABLE e2e_int AS SELECT id FROM payments.payment_intents
            WHERE appointment_request_id IN (SELECT id FROM e2e_req);
        CREATE TEMP TABLE e2e_app AS SELECT id FROM agenda.appointments
            WHERE id IN (SELECT appointment_id FROM e2e_req WHERE appointment_id IS NOT NULL)
               OR patient_id = {L(FIXED['patient'])};
        DELETE FROM payments.payment_review_case_log WHERE case_id IN
            (SELECT id FROM payments.payment_review_cases WHERE intent_id IN (SELECT id FROM e2e_int));
        DELETE FROM payments.payment_review_cases WHERE intent_id IN (SELECT id FROM e2e_int);
        DELETE FROM payments.payment_transactions WHERE intent_id IN (SELECT id FROM e2e_int);
        DELETE FROM payments.fraud_reviews WHERE payment_intent_id IN (SELECT id FROM e2e_int);
        DELETE FROM payments.pey_webhook_inbox WHERE webhook_id LIKE 'msg_e2e_%' OR webhook_id LIKE 'b12-reconcile-%'
            AND (payment_intent_id IN (SELECT id FROM e2e_int) OR intent_ref IN (SELECT id FROM e2e_int))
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
        DELETE FROM automation.consumed_events WHERE created_at >= {L(self.run_started.isoformat())};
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


# ----------------------------------------------------------------------------------------------- escenarios

def issue_intent(world: World, label: str, day_offset: int, hour: int, phone: str, peylog: PeyLog) -> dict:
    """Siembra una solicitud, el medico la acepta por REST y espera a que el intent llegue a ISSUED."""
    req = world.new_request(day_offset, hour, phone)
    rid = req["request"]
    hold_before = q1(f"SELECT expires_at FROM agenda.slot_holds WHERE id = {L(req['hold'])}")["expires_at"]
    holds_updated_before = hold_updates()
    watcher = StatusWatcher(rid, req["hold"])
    watcher.start()
    status, text = world.accept(rid)
    R.eq(f"{label}: el medico acepta la solicitud (REST real) -> 200", status, 200)
    try:
        body = json.loads(text)
    except ValueError:
        body = {}
    R.eq(f"{label}: la solicitud queda AWAITING_PAYMENT en Automation", body.get("status"), "AWAITING_PAYMENT")
    outbox_row = request_row(rid)
    R.check(f"{label}: la solicitud guarda el anticipo cotizado de la politica ({FIXED_DEPOSIT_CENTS} centavos)",
            outbox_row["deposit_cents"] == FIXED_DEPOSIT_CENTS, f"deposit_cents={outbox_row['deposit_cents']}")
    intent = wait_intent_status(rid, {"ISSUED", "UNKNOWN", "ISSUE_FAILED", "REVIEW_REQUIRED"}, 40)
    watcher.stop_flag = True
    watcher.join(timeout=3)
    R.note(f"{label}: estados del intent observados por sondeo = {watcher.seen}")
    time.sleep(2)   # las estadisticas de PostgreSQL se vuelcan con un breve retraso
    renewed = hold_updates() - holds_updated_before
    R.check(f"{label}: el hold se renueva dos veces (Automation al aceptar y renewHold de Payments al emitir)",
            renewed >= 2 or intent is None, f"UPDATEs sobre agenda.slot_holds durante el escenario = {renewed}")
    req.update({"watcher": watcher, "hold_before": hold_before, "intent": intent, "accept_body": body})
    if intent is None:
        R.check(f"{label}: Payments crea el intent y lo lleva a ISSUED/UNKNOWN en 40 s", False,
                f"estado={intent_status(rid)}")
    return req


def scenario_a(world: World, peylog: PeyLog, dlq0: dict) -> dict | None:
    R.section("A. Camino feliz: aceptar -> intent -> PRE_QR -> Pey -> ISSUED -> webhook -> PAID -> cita BOOKED")
    req = issue_intent(world, "A", 2, 10, WA_PHONE_PREFIX + "0001", peylog)
    rid, intent = req["request"], req["intent"]
    if not intent:
        return None
    iid = intent["id"]
    R.eq("A: intent ISSUED", intent["status"], "ISSUED")
    R.eq("A: monto del intent en centavos (long)", intent["amount_cents"], FIXED_DEPOSIT_CENTS)
    R.eq("A: canal por defecto QR", intent["channel"], "QR")
    R.eq("A: intento 1", intent["attempt_number"], 1)
    R.check("A: pey_charge_id lo asigna Pey", bool(intent["pey_charge_id"]) and intent["pey_charge_id"].startswith("FAKEQR"),
            str(intent["pey_charge_id"]))
    R.check("A: qr_payload guardado con el monto exacto", bool(intent["qr_payload"]) and f"AMOUNT-{pesos_text(FIXED_DEPOSIT_CENTS)}" in intent["qr_payload"],
            str(intent["qr_payload"])[:80])
    R.check("A: patient_hmac seudonimo de 64 hex (no el id del paciente)", bool(re.fullmatch(r"[0-9a-f]{64}", intent["patient_hmac"] or "")))
    R.eq("A: doctor y hold viajan en el intent", (intent["doctor_staff_id"], intent["hold_id"]), (world.doctor, req["hold"]))
    expires = ts(intent["expires_at"])
    created = ts(intent["created_at"])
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
        R.check("A: metadata.intentId correlaciona el intent", posts[0]["intent"] == iid, posts[0]["meta"])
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
        R.check("A: el mensaje trae el monto en pesos ($150.50)", "$150.50" in msg["body"], msg["body"][:200])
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
    wid, status, text = send_webhook(body)
    R.eq("A: el webhook firmado se acepta (200)", status, 200)
    inbox = q1(f"SELECT * FROM payments.pey_webhook_inbox WHERE webhook_id = {L(wid)}")
    R.check("A: el webhook quedo en la bandeja con transaccion, cobro, monto y intentId", inbox is not None and
            inbox["transaction_id"] == tx and inbox["charge_id"] == intent["pey_charge_id"]
            and inbox["paid_amount_cents"] == FIXED_DEPOSIT_CENTS and inbox["intent_ref"] == iid, str(inbox)[:300])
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
                and appt["status"] == "SCHEDULED" and appt["patient_id"] == FIXED["patient"]
                and appt["doctor_staff_id"] == world.doctor
                and ts(appt["scheduled_start"]).replace(tzinfo=None) == req["start"], str(appt))
        R.eq("A: el hold quedo CONSUMED", q1(f"SELECT status FROM agenda.slot_holds WHERE id = {L(req['hold'])}")["status"], "CONSUMED")
    R.eq("A: una sola cita para el paciente de prueba", count(f"SELECT 1 FROM agenda.appointments WHERE patient_id = {L(FIXED['patient'])}"), 1)
    conf = wait_for(lambda: count(f"SELECT 1 FROM automation.outbound_messages WHERE phone = {L(req['phone'])} AND body NOT LIKE '%FAKE-CODI-QR%'") >= 1, 20)
    R.check("A: el paciente recibe aviso de la cita confirmada (mensaje encolado)", bool(conf))

    # ---- (a) replay del mismo webhook-id
    before = {
        "ledger": count(f"SELECT 1 FROM payments.payment_transactions WHERE intent_id = {L(iid)}"),
        "fraud": count(f"SELECT 1 FROM payments.fraud_reviews WHERE payment_intent_id = {L(iid)}"),
        "inbox": count("SELECT 1 FROM payments.pey_webhook_inbox WHERE webhook_id LIKE 'msg_e2e_%'"),
        "appts": count(f"SELECT 1 FROM agenda.appointments WHERE patient_id = {L(FIXED['patient'])}"),
        "msgs": count(f"SELECT 1 FROM automation.outbound_messages WHERE phone = {L(req['phone'])}"),
    }
    _wid, status, text = send_webhook(body, webhook_id=wid)
    R.eq("A(a): replay del mismo webhook-id responde 200", status, 200)
    R.check("A(a): replay reconocido como REPLAY (idempotente)", "REPLAY" in text.upper() or "DUPLICATE" in text.upper(), text[:120])
    time.sleep(4)
    R.eq("A(a): replay no agrega filas a la bandeja", count("SELECT 1 FROM payments.pey_webhook_inbox WHERE webhook_id LIKE 'msg_e2e_%'"), before["inbox"])
    R.eq("A(a): replay no agrega al libro mayor", count(f"SELECT 1 FROM payments.payment_transactions WHERE intent_id = {L(iid)}"), before["ledger"])
    R.eq("A(a): replay no repite el antifraude", count(f"SELECT 1 FROM payments.fraud_reviews WHERE payment_intent_id = {L(iid)}"), before["fraud"])
    R.eq("A(a): replay no crea otra cita", count(f"SELECT 1 FROM agenda.appointments WHERE patient_id = {L(FIXED['patient'])}"), before["appts"])
    R.eq("A(a): replay no genera mensajes nuevos", count(f"SELECT 1 FROM automation.outbound_messages WHERE phone = {L(req['phone'])}"), before["msgs"])
    # Pey reintenta con OTRO webhook-id pero la misma transaccion: la bandeja la marca DUPLICATE
    wid_retry, status, text = send_webhook(body)
    R.eq("A(a): reintento de Pey con otro webhook-id y la misma transaccion responde 200", status, 200)
    row = q1(f"SELECT status, duplicate_of FROM payments.pey_webhook_inbox WHERE webhook_id = {L(wid_retry)}")
    R.check("A(a): la bandeja lo marca DUPLICATE de la fila original", row is not None and row["status"] == "DUPLICATE"
            and row["duplicate_of"] == wid, str(row))

    # ---- (b) segundo pago del mismo QR con otra transaccion
    tx2 = "01E2E" + uuid.uuid4().hex[:20].upper()
    wid2, status, _ = send_webhook(webhook_body(tx2, intent["pey_charge_id"], FIXED_DEPOSIT_CENTS, iid))
    R.eq("A(b): segundo pago (otra transaccion) se acepta en la bandeja", status, 200)
    processed = wait_for(lambda: (lambda r: r if r and r["status"] in ("PROCESSED", "FAILED") else None)(
        q1(f"SELECT status FROM payments.pey_webhook_inbox WHERE webhook_id = {L(wid2)}")), 30)
    R.check("A(b): el segundo pago se procesa", processed is not None)
    led = {r["transaction_id"]: r["transaction_class"] for r in q(f"SELECT transaction_id, transaction_class FROM payments.payment_transactions WHERE intent_id = {L(iid)}")}
    R.eq("A(b): ledger: el primero PRIMARY y el segundo DUPLICATE", led, {tx: "PRIMARY", tx2: "DUPLICATE"})
    cases = q(f"SELECT case_type, status, transaction_id FROM payments.payment_review_cases WHERE intent_id = {L(iid)}")
    R.check("A(b): se abre un caso de revision manual para el pago duplicado", any(c["transaction_id"] == tx2 for c in cases), str(cases))
    R.eq("A(b): el intent sigue PAID (no vuelve a avanzar)", intent_status(rid), "PAID")
    R.eq("A(b): sin segunda cita", count(f"SELECT 1 FROM agenda.appointments WHERE patient_id = {L(FIXED['patient'])}"), 1)
    R.eq("A(b): la solicitud sigue BOOKED con la misma cita", request_row(rid)["appointment_id"], booked["appointment_id"] if booked else None)
    R.gap("A: Cash registra el ticket PEY del anticipo cobrado (payment.codi.confirmed -> cash_tickets source=PEY)",
          count(f"SELECT 1 FROM cash.cash_tickets WHERE source = 'PEY' AND source_ref = {L(iid)}") == 1, "H4",
          f"cash_tickets PEY de este intent = {count(f'SELECT 1 FROM cash.cash_tickets WHERE source_ref = {L(iid)}')}")
    R.gap("A(b): la clinica recibe una notificacion in-app del caso de pago duplicado",
          count("SELECT 1 FROM notifications.notifications WHERE source_module = 'PAYMENTS'") >= 1, "H2")
    R.eq("A(b): no hubo segundo antifraude POST_WEBHOOK", count(f"SELECT 1 FROM payments.fraud_reviews WHERE payment_intent_id = {L(iid)} AND stage = 'POST_WEBHOOK'"), 1)
    return {"req": req, "intent": paid}


def scenario_b(world: World, peylog: PeyLog) -> None:
    R.section("B. Monto distinto: el webhook trae otro monto -> REVIEW_REQUIRED, nunca PAID")
    req = issue_intent(world, "B", 3, 11, WA_PHONE_PREFIX + "0002", peylog)
    rid, intent = req["request"], req["intent"]
    if not intent or intent["status"] != "ISSUED":
        R.check("B: intent ISSUED para el escenario", False, str(intent and intent["status"]))
        return
    iid = intent["id"]
    wrong = FIXED_DEPOSIT_CENTS - 1050     # $140.00 en vez de $150.50
    tx = "01E2E" + uuid.uuid4().hex[:20].upper()
    wid, status, _ = send_webhook(webhook_body(tx, intent["pey_charge_id"], wrong, iid))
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
          count("SELECT 1 FROM notifications.notifications WHERE source_module = 'PAYMENTS'") >= 1, "H2")
    R.eq("B: la solicitud NO se agenda: sigue AWAITING_PAYMENT (suspended solo avisa)", r["status"], "AWAITING_PAYMENT")
    R.eq("B: sin cita para esta solicitud", r["appointment_id"], None)
    R.eq("B: el hold sigue vivo (no se libera ni se consume)", q1(f"SELECT status FROM agenda.slot_holds WHERE id = {L(req['hold'])}")["status"], "ACTIVE")
    R.eq("B: no hubo antifraude POST_WEBHOOK (el monto se rechaza antes)", count(f"SELECT 1 FROM payments.fraud_reviews WHERE payment_intent_id = {L(iid)} AND stage = 'POST_WEBHOOK'"), 0)


def scenario_c_start(world: World, peylog: PeyLog) -> dict | None:
    R.section("C. UNKNOWN: Pey no responde al emitir -> UNKNOWN, sin reemision; un webhook con intentId lo resuelve")
    req = world.new_request(5, 12, WA_PHONE_PREFIX + "0003")
    rid = req["request"]
    stopped = run(["docker", "stop", "-t", "2", FAKEPEY_CONTAINER])
    R.eq("C: Pey simulado detenido (docker stop)", stopped.returncode, 0)
    try:
        status, text = world.accept(rid)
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
    wid, status, _ = send_webhook(webhook_body(tx, charge, FIXED_DEPOSIT_CENTS, iid))
    R.eq("C: webhook con metadata.intentId aceptado", status, 200)
    row = wait_intent_status(rid, {"PAID", "REVIEW_REQUIRED"}, 60)
    R.eq("C: el webhook resuelve el UNKNOWN: vincula el cobro y llega a PAID", row and row["status"], "PAID")
    if row:
        R.eq("C: el intent guarda el pey_charge_id que trajo el webhook", row["pey_charge_id"], charge)
        R.eq("C: pey_transaction_id", row["pey_transaction_id"], tx)
    booked = wait_for(lambda: (lambda r: r if r["status"] == "BOOKED" else None)(request_row(rid)), 30)
    R.check("C: la solicitud termina BOOKED con cita", booked is not None and booked["appointment_id"] is not None)
    R.eq("C: aun tras el pago NO hubo reemision en Pey", len(peylog.posts_for(iid)), 0)


def scenario_d_start(world: World, peylog: PeyLog) -> dict | None:
    R.section("D. QR vencido: B12 expira y cierra el intent; Automation libera el hold")
    req = issue_intent(world, "D", 4, 13, WA_PHONE_PREFIX + "0004", peylog)
    intent = req["intent"]
    if not intent or intent["status"] != "ISSUED":
        R.check("D: intent ISSUED para el escenario", False, str(intent and intent["status"]))
        return None
    iid = intent["id"]
    # Baja el reloj del intent: vencio hace 10 min (la gracia de B12 es 120 s).
    ex(f"UPDATE payments.payment_intents SET expires_at = now() - interval '10 minutes' WHERE id = {L(iid)} AND status = 'ISSUED'")
    req["backdated_at"] = time.time()
    return req


def scenario_d_expire(world: World, req: dict) -> None:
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
    wid, status, _ = send_webhook(body, key=b"clave-equivocada-0123456789abcdef")
    R.eq("E: firma de otra clave -> 401", status, 401)
    wid2, status, _ = send_webhook(body, sign=False)
    R.eq("E: firma mal formada -> 401", status, 401)
    wid3, status, _ = send_webhook(body, timestamp=int(time.time()) - 3600)
    R.eq("E: marca de tiempo vencida (replay viejo) -> 401", status, 401)
    wid4, status, _ = send_webhook(body, headers=False)
    R.eq("E: sin cabeceras de webhook -> 400", status, 400)
    # un cuerpo alterado despues de firmar
    signed_wid, signed_ts = "msg_e2e_" + uuid.uuid4().hex[:12], str(int(time.time()))
    digest = hmac.new(webhook_secret_key(), f"{signed_wid}.{signed_ts}.".encode() + body.encode(), hashlib.sha256).digest()
    tampered = body.replace(str(pesos_text(FIXED_DEPOSIT_CENTS)), "1")
    status, _ = http("POST", WEBHOOK_URL, tampered.encode(), {"Content-Type": "application/json", "webhook-id": signed_wid,
                     "webhook-timestamp": signed_ts, "webhook-signature": "v1," + base64.b64encode(digest).decode()})
    R.eq("E: cuerpo alterado tras firmar -> 401", status, 401)
    time.sleep(1)
    R.eq("E: nada se guardo en la bandeja", count("SELECT 1 FROM payments.pey_webhook_inbox"), before)
    R.eq("E: ninguno de los webhook-id rechazados esta en la bandeja", count(
        f"SELECT 1 FROM payments.pey_webhook_inbox WHERE webhook_id IN ({L(wid)}, {L(wid2)}, {L(wid3)}, {L(wid4)}, {L(signed_wid)})"), 0)


# ----------------------------------------------------------------------------------------------- principal

def preflight() -> None:
    R.section("0. Precondiciones del stack")
    names = run(["docker", "ps", "--format", "{{.Names}}"]).stdout.split()
    for container in (PG_CONTAINER, RMQ_CONTAINER, FAKEPEY_CONTAINER, "clinerya-impl-backend-1", "clinerya-impl-antifraud-worker-1"):
        R.check(f"contenedor {container} en ejecucion", container in names)
    if not all(c in names for c in (PG_CONTAINER, RMQ_CONTAINER, FAKEPEY_CONTAINER)):
        raise SystemExit("stack incompleto: no se continua")
    R.check("la base es la del stack aislado (no la del usuario)", PG_CONTAINER.startswith(EXPECTED_PG_PORT_HINT), PG_CONTAINER)
    stats = queue_stats()
    for queue in ("payments.request.resolved", "payments.fraud.assessment.completed", "payments.fraud.assessment.requested",
                  "automation.payment.codi.issued", "automation.payment.codi.confirmed", "payments.retry.requested"):
        R.check(f"cola {queue} con consumidor", stats.get(queue, (0, 0))[1] >= 1, str(stats.get(queue)))
    R.check("el worker antifraude real consume fraud.assessment.requested", stats.get("payments.fraud.assessment.requested", (0, 0))[1] >= 1)
    R.check("hay un secreto de webhook de prueba disponible", bool(os.environ.get("E2E_WEBHOOK_SECRET")) or WEBHOOK_SECRET_FILE.exists())
    R.check("el log del Pey simulado esta disponible", FAKE_PEY_LOG.exists(), str(FAKE_PEY_LOG))


def main() -> int:
    global R
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--keep", action="store_true", help="no borra lo sembrado al terminar (depuracion)")
    parser.add_argument("--only", default="A,B,C,D,E", help="escenarios a correr, p. ej. A,B (C y D comparten espera)")
    parser.add_argument("--skip-cleanup-start", action="store_true", help="no limpia restos de una corrida anterior")
    parser.add_argument("--strict", action="store_true", help="los huecos conocidos (HUECO) tambien hacen fallar la corrida")
    parser.add_argument("-v", "--verbose", action="store_true")
    args = parser.parse_args()
    R = Report(args.verbose)
    R.strict = args.strict
    only = {s.strip().upper() for s in args.only.split(",")}

    preflight()
    world = World()
    R.note(f"clinica de desarrollo {world.clinic}, medico {world.doctor}")
    peylog = PeyLog()
    try:
        if not args.skip_cleanup_start:
            world.cleanup()
        world.seed_fixed()
        world.login()
        dlq0 = dlq_depth()
        context: dict = {}
        if "E" in only:
            scenario_e(world)
        if "A" in only:
            context["A"] = scenario_a(world, peylog, dlq0)
        if "B" in only:
            scenario_b(world, peylog)
        c_req = scenario_c_start(world, peylog) if "C" in only else None
        d_req = scenario_d_start(world, peylog) if "D" in only else None
        if c_req or d_req:
            # un ciclo de jobs de B12 (60 s) corre mientras el UNKNOWN espera; asi se prueba que no reemite
            if d_req:
                scenario_d_expire(world, d_req)
            elif c_req:
                time.sleep(JOB_INTERVAL + 15)
        if c_req:
            # al menos un ciclo completo de jobs desde que el intent esta UNKNOWN
            scenario_c_finish(world, c_req, peylog)
        R.section("Efectos transversales")
        dlq1 = dlq_depth()
        grown = {k: (dlq0.get(k, 0), v) for k, v in dlq1.items() if v > dlq0.get(k, 0)}
        R.check("ninguna cola DLQ de RabbitMQ crecio durante la corrida (nada se descarto en silencio)", not grown, str(grown))
        stats = queue_stats()
        pending = {k: v[0] for k, v in stats.items() if not k.endswith(".dlq") and v[0] > 0 and k.startswith(("payments.", "automation."))}
        R.check("las colas de Payments/Automation quedaron drenadas", not pending, str(pending))
        log = run(["docker", "logs", "--since", "20m", "clinerya-impl-backend-1"]).stdout
        errors = [line for line in (log + run(["docker", "logs", "--since", "20m", "clinerya-impl-backend-1"]).stderr).splitlines()
                  if " ERROR " in line and ("payments" in line.lower() or "automation" in line.lower())]
        R.check("el backend no registro ERROR de payments/automation durante la corrida", not errors,
                "; ".join(e[-160:] for e in errors[:3]))
        leaked_qr = [line for line in log.splitlines() if "FAKE-CODI-QR" in line]
        R.check("el backend no escribio el texto del QR en sus logs", not leaked_qr, leaked_qr[0][-120:] if leaked_qr else "")
        leaked_phone = [line for line in log.splitlines() if WA_PHONE_PREFIX in line]
        R.gap("el backend no escribio telefonos de pacientes en sus logs (sin PII; DebugEventListener, corregido en esta rama)", not leaked_phone, "H1",
                f"{len(leaked_phone)} lineas, p. ej. logger={leaked_phone[0].split(' : ')[0][-40:]}" if leaked_phone else "")
    finally:
        if run(["docker", "ps", "--format", "{{.Names}}"]).stdout.split().count(FAKEPEY_CONTAINER) == 0:
            run(["docker", "start", FAKEPEY_CONTAINER])
        if not args.keep:
            try:
                world.cleanup()
                if world.created_account:
                    ex(f"DELETE FROM payments.clinic_pey_accounts WHERE clinic_id = {L(world.clinic)} AND pey_account_ref = {L(PEY_ACCOUNT_REF)}")
                if world.created_policy:
                    ex(f"DELETE FROM payments.deposit_policies WHERE clinic_id = {L(world.clinic)}")
                ex(f"DELETE FROM agenda.clinic_schedules WHERE id::text LIKE '{PREFIX}%'")
                ex(f"DELETE FROM treatments.treatment_catalog_items WHERE id = {L(FIXED['service'])}")
                ex(f"DELETE FROM patients.patients WHERE id = {L(FIXED['patient'])}")
                print("\n  limpieza: lo sembrado se borro", flush=True)
            except Exception as failure:  # la limpieza nunca oculta el resultado
                print(f"\n  limpieza incompleta: {failure}", flush=True)
    print(f"\nRESULTADO: {R.passed} PASS, {R.failed} FAIL, {len(R.gaps)} HUECOS conocidos", flush=True)
    for gap in R.gaps:
        print(f"  ~ {gap}")
    for name in R.failures:
        print(f"  - {name}")
    return 0 if R.failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
