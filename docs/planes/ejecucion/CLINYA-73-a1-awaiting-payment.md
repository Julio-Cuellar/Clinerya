# CLINYA-73 · A1 · AWAITING_PAYMENT (Agenda + Automation) — informe de ejecución

Agente: Claude C1. Rama: `CLINYA-73-a1-awaiting-payment`. Plan: CLINYA-2 v4.19, ola 1.

## 1. Tareas completadas y commits

| Bloque | Commit | Contenido |
|---|---|---|
| 1 Agenda | `267dd52` | `renewHold` (E13: CAS desde ACTIVE bajo el bloqueo del médico, nunca acorta, rechaza `expires_at <= now`), `HoldTime` (única conversión Instant↔hora civil, I11), CAS en `releaseHold`/`bookHeldSlot`. |
| 2 Automation | `04113aa` | Migración M5, estados `AWAITING_PAYMENT`/`PAYMENT_FAILED`/`PAYMENT_BOOKING_FAILED`, columnas de pago, `consumed_events`, `DepositDecisionPort`, `PaymentWindowPolicy`, `HoldInfo`, `renew`/`lockSchedule`, CAS y barrido del repositorio. |
| 3 Contrato y flujos | (ver `git log`, tercer commit) | `request.resolved` ampliado, `PAYMENT_REQUIRED`, `accept`/`choose` con anticipo (C-3/C-5), chat sin confirmar cita, barrido E10 por solicitud, wiring Spring. |

## 2. Pruebas

Comando (por módulo, sin tocar el repo completo):

```
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-automation/clinerya-automation-infra -am
```

Resultado real (BUILD SUCCESS, 0 fallos, 0 errores): agenda-domain 213, agenda-infra 38, automation-domain 371, automation-infra 105 (más los módulos de los que dependen).

RED → GREEN:
- Bloque 1 (RED de compilación): `OnlineBookingRenewHoldTest ... cannot find symbol: method renewHold(UUID,UUID,Instant)`. GREEN: agenda-domain 213 / infra 38.
- Bloque 2 (RED): `DepositDecisionPortTest ... package com.jclinical.automation.domain.ports.out.DepositDecisionPort does not exist`. GREEN: automation-domain 338 / infra 95 en ese momento.
- Bloque 3 (RED): `AppointmentRequestPaymentFlowTest ... cannot find symbol`, `ConversationPaymentRequiredTest`, `BookingToolsTest`, `AppointmentRequestResolvedEventCompatibilityTest` y `AutomationPaymentConfigTest` sin símbolos (`ChoiceResult`, `choose`, `requiresPayment`, `automationPaymentWindowPolicy`, ...). Primer GREEN parcial tuvo 2 fallos de texto (el mensaje decía "confirmada"); se corrigió el texto y quedó en verde.

Cobertura: no hay jacoco configurado. Estimación por inspección: cada rama nueva (anticipo sí/no, reprogramación, renovación rechazada, CAS perdido, barrido: antes/después del margen, adoptado, CAS perdido, fallo aislado por solicitud, orden de bloqueos y de liberaciones, compatibilidad de mensajes viejos) tiene al menos una prueba; estimado > 85 % de líneas nuevas.

## 3. Lo que NO se pudo ejecutar

- No hay Docker ni PostgreSQL: `tools/migrations/automation_m5_schema_test.sh` (solo `bash -n`), carreras reales de CAS e IT-12/IT-12a (DST con zonas reales y BD) sin ejecutar. `tools/migrations/check_migrations.py --base-ref integraciones-y-pruebas` y `unittest` de migraciones sí corrieron en OK.
- `clinerya-automation-infra` no compila offline con el `pom.xml` original: faltan en `~/.m2` `spring-boot-starter-websocket:3.5.16`/`spring-websocket` de la BOM. Las pruebas de infra se corrieron con un cambio TEMPORAL del pom (websocket 3.5.0/6.2.7) que NO se commiteó y se revirtió. Con el pom original deben correrse en un entorno con red/caché completa.
- No se corrió el arranque de Spring ni `clinerya-app` completo.

## 4. Contratos para otros agentes

- `OnlineBookingUseCase.renewHold(UUID clinicId, UUID holdId, Instant requestedExpiresAt): SlotHold`; `Instant expiryOf(SlotHold)`; `OnlineBookingService.lockDoctorSchedule(clinicId, doctorStaffId)`.
- `SlotHoldRepositoryPort.transitionStatus(holdId, clinicId, expected, next)`, `extendActive(...)`.
- `SlotBookingPort`: `hold(...) -> HoldInfo(holdId, expiresAt)`, `renew(clinicId, holdId, Instant)`, `lockSchedule(clinicId, doctorStaffId)`.
- `AppointmentRequestRepositoryPort`: `compareAndSet(Status expected, AppointmentRequest next)`, `findAwaitingPaymentSweepable(Instant cutoff)`, `expireIfSweepable(requestId, clinicId, cutoff)`.
- `DepositDecisionPort.decide(AppointmentRequest) -> DepositDecision(long depositCents)` (`NONE`, `required()`); bean por defecto `NoDepositDecisionAdapter`. B2/A3 deben sustituir ese bean (o declarar el suyo `@Primary`). Con `replacesAppointmentId != null` el servicio devuelve NONE sin consultar el puerto.
- Evento `request.resolved` (routing `APPOINTMENT_REQUEST_RESOLVED`): campos nuevos `holdId, doctorStaffId, depositCents (Long), validUntil (Instant UTC)`; nuevo `Outcome.PAYMENT_REQUIRED`; `requiresPayment()` solo es true si el outcome y los 4 campos están completos. Sin `patientId` (I9). Constructor de 11 args conservado. En `EXPIRED` de una solicitud que esperaba pago también viajan `depositCents`/`validUntil`.
- M5 (`V20261212_1000__automation_awaiting_payment.sql`): `appointment_requests.status varchar(30)` + CHECK con los 3 estados nuevos; columnas `valid_until timestamptz`, `payment_event_adopted boolean NOT NULL DEFAULT false`, `active_intent_id uuid`, `active_attempt int NOT NULL DEFAULT 0`, `deposit_cents bigint`; índice parcial de barrido; tabla `automation.consumed_events(event_id uuid PK, created_at)`. Predicado único de barrido: `status='AWAITING_PAYMENT' AND payment_event_adopted=FALSE AND valid_until < now - M_barrido`.
- `AppointmentRequestPort.choose(...) -> ChoiceResult(appointmentId, paymentRequired)`; `chooseOption` devuelve null si exige pago. `ConversationState.ESPERANDO_PAGO` (sin CHECK en BD).
- `PaymentWindowPolicy(paymentWindow, sweepMargin, issueBudget)`; propiedades `app.automation.payment.window` (PT30M), `app.payments.sweep-margin` (PT3M), `app.payments.issue-budget` (PT1M). `application.yml` no se tocó.
- `AppointmentRequestService.TransactionBoundary`: el barrido corre cada solicitud en su TX; `TransactionalAppointmentRequestUseCase.expireOverdue` ya no es `@Transactional`.
- Orden de bloqueos §6.1 en `accept`/`choose`/barrido: bloqueo del médico → hold → solicitud.

## 5. Archivos fuera de alcance

Ninguno fuera de `clinerya-agenda`, `clinerya-automation`, la migración M5 en `clinerya-app` y `tools/migrations/automation_m5_schema_test.sh`. El `pom.xml` de automation-infra se modificó temporalmente y se revirtió.

## 6. Discrepancias y dudas

1. Fórmula `ventana_de_pago > M_barrido + N`: por I12, N ya está dentro de M_barrido; se tomó la lectura conservadora (N como `issueBudget` aparte, default 1 min).
2. DST: `expires_at` queda en hora civil (no se migra); la conversión está centralizada en `HoldTime`. En `America/Mexico_City` no hay DST; IT-12a no ejecutado.
3. El bean `DepositDecisionPort` por defecto debe reemplazarse por B2/A3.
4. `chooseOption` devuelve null cuando se exige pago; los llamadores nuevos deben usar `choose`.
5. Se añadió `ConversationState.ESPERANDO_PAGO` (no estaba explícito en el brief).
6. El mensaje de PAYMENT_REQUIRED al paciente solo anuncia el monto y que el horario se agenda al recibir el pago; las instrucciones de pago (CoDi/Pey) las envía el flujo de Payments.
7. `accept` con anticipo: una renovación rechazada se reporta como `IllegalStateException` "La solicitud venció…"; en `choose` es `SlotNoLongerAvailableException` (opción tratada como ocupada, O-O).
