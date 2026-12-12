# Prueba de punta a punta del flujo de pago (CLINYA-2)

`pey_payment_flow_e2e.py` recorre el flujo completo de un anticipo CoDi con la aplicación real, PostgreSQL real,
RabbitMQ real y el servicio antifraude real (API + worker). **El único doble es Pey** (`fake_pey.py`): Pey solo tiene
producción y esta prueba jamás lo toca ni usa credenciales reales.

Python 3 estándar (sin dependencias); habla con la aplicación por HTTP y con PostgreSQL/RabbitMQ por `docker exec`.

## Qué prueba

| Escenario | Qué recorre | Aserciones clave |
|---|---|---|
| **A** camino feliz | El médico acepta la solicitud por REST (`POST /appointment-requests/{id}/accept`) → Automation publica `appointment.request.resolved(PAYMENT_REQUIRED)` por su outbox → Payments crea el intent (`ASSESSING`) → PRE_QR real → renueva el hold → `POST /codi/qr` al Pey simulado → `ISSUED` → `payment.codi.issued` → Automation (`AWAITING_PAYMENT`, `active_intent_id`, mensaje de WhatsApp encolado con monto y código) → webhook firmado `codi.qr.payment_received` → bandeja → `RISK_PENDING` → `fraud.assessment.requested` → worker real → `completed` → `PAID` → `payment.codi.confirmed` → A5 → cita `BOOKED` | monto en pesos exactos (`150.5`), `metadata.intentId`, una sola llamada a Pey, `qr_payload`/`pey_charge_id`/`expires_at`, hold renovado, ledger `PRIMARY`, cita en Agenda y hold `CONSUMED` |
| **A(a)** replay | mismo `webhook-id`; mismo `transactionId` con otro `webhook-id` | `REPLAY`/`DUPLICATE` sin efectos nuevos (bandeja, ledger, antifraude, citas, mensajes) |
| **A(b)** segundo pago | otro `transactionId` sobre el mismo QR ya pagado | ledger `DUPLICATE`, caso de revisión, intent sigue `PAID`, sin segunda cita |
| **B** monto distinto | webhook con $140.00 en lugar de $150.50 | `REVIEW_REQUIRED`, dinero en el ledger, caso `AMOUNT_MISMATCH`, sin cita, hold vivo, aviso de «verificando pago» al paciente |
| **C** `UNKNOWN` | para el Pey simulado (`docker stop`), el médico acepta | intent `UNKNOWN`, sin `pey_charge_id`, hold intacto; tras reiniciar Pey y un ciclo de jobs **sigue sin reemisión**; un webhook con `metadata.externalMetadata.intentId` lo vincula, llega a `PAID` y la cita queda `BOOKED` |
| **D** QR vencido | baja `expires_at` del intent por SQL | B12 (jobs reales): `ISSUED→EXPIRED→CLOSED`, `payment.codi.failed`, Automation: `PAYMENT_FAILED`, hold liberado, aviso al paciente, sin ledger |
| **E** firma inválida | firma ajena, mal formada, marca de tiempo vieja, sin cabeceras, cuerpo alterado | 401/400 y nada en la bandeja |
| transversales | | ninguna DLQ de RabbitMQ crece, colas drenadas, sin `ERROR` de payments/automation, sin QR ni teléfonos en logs |

Los **huecos conocidos** (`HUECO`) son defectos ya documentados en `docs/planes/ejecucion/CLINYA-2-e2e-pago.md`
(H1–H4). No fallan la corrida; con `--strict` sí. Cuando se cierran, el script lo anuncia como `PASS`.

## Requisitos

El stack aislado del orquestador (`_briefs/stack/compose.yml`, proyecto `clinerya-impl`) arriba:
backend `http://localhost:18082` (perfil `local`, `APP_PAYMENTS_CODI_ISSUANCE_ENABLED=true`,
`APP_PAYMENTS_JOBS_ENABLED=true`), PostgreSQL `clinerya-impl-postgres-1`, RabbitMQ `clinerya-impl-rabbitmq-1`,
antifraude y su worker, y `clinerya-impl-fakepey-1`. Usuario de desarrollo `demo@medicloud.local` (clínica «Clinica Demo»).
**No lo uses contra `clinerya-postgres`/`clinerya-backend` (los del usuario): el script escribe y borra datos.**

## Uso

```bash
python3 tools/e2e/pey_payment_flow_e2e.py            # todo (≈ 3 min: espera dos ciclos de 60 s de los jobs de B12)
python3 tools/e2e/pey_payment_flow_e2e.py --only A,B,E   # sin esperas largas (≈ 40 s)
python3 tools/e2e/pey_payment_flow_e2e.py --keep -v  # no borra lo sembrado; imprime el detalle de cada aserción
python3 tools/e2e/pey_payment_flow_e2e.py --strict   # los HUECOS conocidos también fallan
```

Código de salida 0 solo si todas las aserciones (no `HUECO`) pasan. El escenario C usa `docker stop/start` del Pey
simulado; el script siempre lo vuelve a arrancar (también si falla).

Variables opcionales: `E2E_BASE_URL`, `E2E_PG_CONTAINER`, `E2E_PG_DB`, `E2E_RABBIT_CONTAINER`, `E2E_FAKEPEY_CONTAINER`,
`E2E_STACK_DIR`, `E2E_FAKE_PEY_LOG`, `E2E_WEBHOOK_SECRET_FILE` (o `E2E_WEBHOOK_SECRET`), `E2E_LOGIN_EMAIL`,
`E2E_LOGIN_PASSWORD`, `E2E_OVERWRITE=1` (acepta reemplazar una política de depósito/cuenta de Pey ajenas en el stack aislado).
El secreto del webhook es el de **prueba** del stack (`test-webhook-secret.txt`); no se imprime.

## Qué siembra y cómo limpia

Idempotente (`ON CONFLICT`) y solo con ids `e2e0…`, teléfonos `52559999xxxx` y webhooks `msg_e2e_…`:

- horario de atención de 7 días (`agenda.clinic_schedules`; la cita pagada lo exige),
- servicio de catálogo de precio fijo ($600.00, visible para el asistente: lo exige la cotización de anticipo),
- paciente de prueba (teléfono de 10 dígitos),
- cuenta de Pey de la clínica (`payments.clinic_pey_accounts`, `bankAccountId` ficticio) y política de depósito fija
  de $150.50 con QR de 900 s (solo si no existían; si existen y difieren aborta salvo `E2E_OVERWRITE=1`),
- por escenario: conversación, solicitud `PENDING` y hold de Agenda vigente del médico (días +2…+5, UTC: el stack corre en UTC).

Al empezar borra restos de una corrida anterior y al terminar borra todo lo sembrado y sus efectos (intents, ledger,
bandeja, antifraude, casos, mensajes, citas, recordatorios, `consumed_events` nuevos). Con `--keep` no limpia al terminar.
El contador del Pey simulado se reinicia al reiniciarlo (`FAKEQR00000001`): hay un índice único sobre
`pey_charge_id`, por eso conviene no usar `--keep` antes de otra corrida.

## Lo que NO prueba

- Pey real (no existe sandbox) ni el envío real a Meta/WhatsApp: se verifica la fila/cola de `automation.outbound_messages`
  (quedan `FAILED` por falta de credenciales de Meta, que es lo esperado).
- Los estados transitorios `ASSESSING`/`ISSUING`/`RISK_PENDING` se observan por sondeo (informativo, `NOTA`), no se aseveran;
  su paso se prueba por sus efectos (`fraud_reviews`, `pey_charge_id`, ledger, evento consumido).
- Los plazos reales de 5 min de `close-after` y de 3 min de `orphan-after`: el escenario D envejece `updated_at` por SQL.
