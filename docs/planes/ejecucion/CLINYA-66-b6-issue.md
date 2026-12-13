# CLINYA-66 · B6 + B6b · Emisión del CoDi y reintento — informe de ejecución

Agente: W3C (ola 3). Rama: `CLINYA-66-b6-issue`. Plan: CLINYA-2 v4.19, filas B6 y B6b de §8.

## 1. Tareas y commits

| Tarea | Commit | Contenido |
|---|---|---|
| B6 | este commit | Servicio de dominio `CodiIssuanceService` (TX1/TX2/TX3 de §6.1), puertos, `JdbcIssuanceStore`, `JdbcPreQrSignals`, adaptador de Agenda (`renewHold`), contrato `core.payments.PaymentRequestContactPort` + adaptador de Automation, seudónimo HMAC, listener de `appointment.request.resolved` (cola nueva `payments.request.resolved`), migración `V20261213_1000` (`qr_payload`), configuración con bandera. |
| B6b | este commit (el commit original se perdió en un apagón y se rehízo desde el árbol de trabajo íntegro) | `RetryRequestedListener` sobre `payments.retry.requested` y su cableado; la lógica del intento n+1 vive en el mismo servicio (E4/E5, `payment.retry.rejected`) y sus pruebas de dominio están en el primer commit. |

## 2. Pruebas (comandos y resultados reales)

```
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-payments/clinerya-payments-infra,clinerya-messaging,clinerya-automation/clinerya-automation-infra,clinerya-core -am
mvn -o test -pl clinerya-app -am -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false
```

- Primer comando: BUILD SUCCESS, 0 fallos/errores (payments-domain 285, de ellos 43 de `CodiIssuanceServiceTest`; payments-infra, messaging, automation-domain/infra y agenda-domain en verde).
- Verificación final de `clinerya-app`: 15 pruebas (ArchUnit de aislamiento de Payments/Automation, permisos, `DomainEventTopologyTest`), 0 fallos, BUILD SUCCESS.
- Contra PostgreSQL real (base temporal creada y borrada por el agente, `localhost:55432`; variables `PAYMENTS_IT_JDBC_URL/USER/PASSWORD`, `-Dtest=...IT`): `JdbcIssuanceStoreIT` 9/9 y `CodiIssuanceFlowIT` 7/7, ambas en verde. `CodiIssuanceFlowIT` comprueba el orden de transacciones: durante `renewHold` y `createCharge` no hay TX abierta y otra conexión toma `SELECT ... FOR UPDATE NOWAIT` sobre intents, comandos y revisiones sin bloqueo; E4 con 8 hilos (mismo evento: 1 intent, 1 llamada a Pey, 1 `issued`; eventos distintos de una solicitud: 1 vivo, 7 `REJECTED_LIVE_INTENT`); atomicidad estado+evento (fallo del evento revierte el CAS y el replay reanuda); evento vencido sin intent; reintento rechazado y su replay tras liberar el índice.
- `tools/migrations/payments_qr_payload_schema_test.sh` (con el shim de psql): 8 comprobaciones PASS (columna, CHECK, sin FKs, datos previos intactos, revert/reapply).
- `check_migrations.py --base-ref integraciones-y-pruebas`: OK (88 archivos, 5 nuevos).
- RED observado: compilación fallida por símbolos inexistentes (`IssuanceStore`, `JdbcIssuanceStore`, `AgendaHoldRenewalAdapter`, `RequestResolvedListener`, `PaymentRequestContactAdapter`, ...) antes de cada implementación; GREEN con los comandos anteriores. Un test mal escrito (`theQrTtlIsCappedAtTheConfiguredPeyMaximum`) se corrigió; un caso de prueba de configuración reveló que un placeholder sin resolver se aceptaba como secreto y se endureció `HmacPatientPseudonymizer`.

Cobertura: jacoco no está configurado; no se midió. Por inspección, cada rama nueva del servicio (expiración N-22/N-23/N-24 incl. frontera `now == validUntil`, replay, resume, ISSUING nunca reemitido, BLOCK/REVIEW/error antifraude, cuenta/política/límite, hold rechazado/error, Pey Rejected/Unknown/excepción/cargo mayor que hold/CAS perdido, PUSH sin teléfono, índices E4/E5, B6b) tiene al menos una prueba; estimado > 85 %. No es una medición.

## 3. No ejecutado

- Pey real, Agenda real sobre BD, RabbitMQ real, Docker/Testcontainers: no se corrieron (dobles locales). Los `*IT` no los ejecuta surefire; se corren a mano con las variables indicadas.
- No se arrancó la aplicación completa con la emisión encendida (`issuance-enabled=true`) ni contra Rabbit.
- No hay medición de cobertura.

## 4. Contratos para otros

- `core.payments.PaymentRequestContactPort.findByRequest(clinicId, requestId): Optional<PaymentRequestContact(patientId, phoneNumber)>` (toString redactado). Implementa Automation (`PaymentRequestContactAdapter`, 10 dígitos nacionales); consume Payments.
- Propiedades: `app.payments.codi.issuance-enabled` (false), `.channel` (QR), `.max-reissues` (2), `.hold-margin` (PT10M), `.concept`, `.max-charge-cents` (100000000), `app.payments.pey.max-qr-ttl-seconds` (3600), `app.payments.antifraud.patient-hmac-secret` (sin default; arranque falla si la emisión está encendida sin él) y `.patient-hmac-kid` (v1).
- Cola nueva `payments.request.resolved` ligada a `appointment.request.resolved`; `DomainEventRoutingInventory` ahora `automation,payments`.
- Columna `payments.payment_intents.qr_payload TEXT` (1..4000): el texto del QR se persiste ahí, nunca se registra en logs.
- Eventos: `payment.codi.issued/failed/suspended`, `payment.retry.rejected` con ids deterministas (`PaymentEventIds`, UUIDv5). `intentId` de `request.resolved` = UUIDv5 del `eventId`; en B6b lo impone Automation.
- `consumed_commands(command_id)` es la clave de idempotencia; `fraud_reviews` PRE_QR con `request_id = FraudContractIds.preQrRequestId(intentId)`.

## 5. Archivos fuera de Payments

`clinerya-core` (contrato nuevo), `clinerya-automation-infra` (adaptador y config nuevos), `clinerya-messaging` (`DomainEventRoutingInventory`), `clinerya-app` (`application.yml`, migración), `tools/migrations/`, `clinerya-payments-infra/pom.xml` (dependencia `clinerya-agenda-domain`).

## 6. Discrepancias y dudas

1. `PaymentCodiIssuedEvent` no lleva `qrString` (contrato exacto): se persiste en `qr_payload`; falta un lector (entrega al paciente) en otra tarea.
2. Un intent `ISSUING` nunca se reanuda en B6 (B12 lo lleva a UNKNOWN). Si falla la TX3 tras éxito en Pey, el cargo se pierde hasta B12/webhook.
3. Si el CAS a UNKNOWN se pierde tras cargo aceptado, se adjunta el cargo sin emitir `suspended`.
4. Las señales PRE_QR son aproximaciones (holds vencidos ≈ intents `EXPIRED` de 7 días).
5. La cola `payments.request.resolved` comparte clave de dead letter con la de Automation (misma clave del evento).
6. El plan A1 mencionaba un puerto de lectura de Automation que no existía: se creó el contrato en core.
7. Se añadieron defaults seguros de `max-charge-cents` y `max-qr-ttl-seconds` en `application.yml`: esto crea `DepositPolicyService`/`DepositQuotePort` (B2/A3) en el arranque normal, lo que activa la cotización de anticipos en Automation; revisar si es deseado.
8. La emisión está apagada por defecto (bandera); no ejecuta Pey salvo que se encienda explícitamente.
