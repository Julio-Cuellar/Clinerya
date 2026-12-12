# CLINYA-67 (B8) y CLINYA-68 (B9): webhook de Pey → antifraude post-pago → PAID/REVIEW

Rama `CLINYA-67-b8-b9`, plan CLINYA-2 v4.19. Agente W3B (ola 3).

## Qué hace

**B8 (CLINYA-67).** `WebhookProcessingService.processPending` toma filas `RECEIVED` de pago liquidado de `payments.pey_webhook_inbox` (`FOR UPDATE SKIP LOCKED`), una transacción por fila:

1. Resuelve el intent por `payment_intents.pey_charge_id = chargeId`; si no hay, por `metadata.externalMetadata.intentId` (`intent_ref`), y en ese caso enlaza el cobro al intent (`UNKNOWN` se resuelve así, nunca se reemite a ciegas).
2. Registra el pago en el ledger con `HardConflictService` (B14: PRIMARY/DUPLICATE/LATE, casos, `moveToReview`). B8 no escribe `payment_transactions` por su cuenta.
3. Si es elegible: CAS `→ RISK_PENDING`, arma el contexto POST_WEBHOOK (`JdbcPostWebhookContext`) y encola `fraud.assessment.requested` en el outbox compartido; marca la fila `PROCESSED` con `payment_intent_id`. Todo en la misma transacción: si algo falla, la fila queda `RECEIVED`, con un intento contado y un código en `last_error`.
4. Monto desconocido/distinto, moneda o fecha de pago desconocidas → `REVIEW_REQUIRED` (nunca `PAID`) + `payment.codi.suspended`. Intent aún `ASSESSING`/`ISSUING` o sin intent → la fila espera (`RECEIVED`). Intent terminal/expirado → se registra en el ledger y B14/B11 abren el caso (ni se pierde ni se confirma).
5. Las filas `UNPARSEABLE`, `DUPLICATE` y de otros tipos de evento no se consumen.

**B9 (CLINYA-68).** `FraudCompletedListener` consume `payments.fraud.assessment.completed` → `FraudCompletedService.onCompleted`, en una transacción: guarda `fraud_reviews` (idempotente por `correlationEventId`), y si el intent sigue en `RISK_PENDING`: `ALLOW` y monto/moneda/cobro coherentes con el ledger → `PAID` (columnas `paid_amount_cents`, `paid_at`, `pey_transaction_id` del cobro primario) + `payment.codi.confirmed`; `REVIEW`/`BLOCK` o incoherencia → `REVIEW_REQUIRED` con `failure_reason` (`FRAUD_REVIEW`, `FRAUD_BLOCK`, `AMOUNT_MISMATCH`, `NO_PRIMARY_TRANSACTION`) + `payment.codi.suspended`. No escribe `payment_transactions`.

## Archivos principales

- Dominio: `webhook/WebhookProcessingService`, `PendingWebhook`, `WebhookDispatchPort`, `IntentLinkPort`, `DispatchReport`; `intent/IntentSettlementPort`; `fraud/FraudCompletedService`, `FraudReviewPort`, `PostWebhookContext(Port)`; `events/DeterministicIds`, `PaymentEventsPort`, `SuspendedPayment`.
- Infra: `JdbcWebhookDispatchInbox`, `JdbcIntentLinks`, `JdbcIntentSettlement`, `JdbcFraudReviews`, `JdbcPostWebhookContext`, `events/OutboxPaymentEvents` (implementa `PaymentOutboxPort` y `PaymentEventsPort`), `events/FraudAssessmentRequestedMessage`, `FraudCompletedListener`, `PeyWebhookDispatchScheduler`, `PaymentWebhookDispatchConfig`, `PaymentFraudCompletedConfig`.
- Migración `V20261213_0900__payments_webhook_dispatch.sql` (columnas `intent_ref`, `paid_at`, `payment_intent_id` en la bandeja; ver `docs/migraciones-payments.md`).

## Contratos que otros necesitan

- `payment.codi.confirmed` (congelado): `PaymentCodiConfirmedEvent(eventId, clinicId, requestId, intentId, attemptNumber, amountCents long, paidAt Instant, occurredAt Instant)`. `eventId` = UUIDv5(intentId, `payment.codi.confirmed`): el mismo intent siempre produce el mismo id (los consumidores deduplican). Sin PII.
- `payment.codi.suspended`: `PaymentCodiSuspendedEvent(eventId, clinicId, requestId, intentId, attemptNumber, reason, occurredAt)`; `eventId` = UUIDv5(intentId, `payment.codi.suspended:<reason>`).
- `fraud.assessment.requested`: cuerpo del contrato antifraude v1.0 con instantes ISO-8601 (`FraudAssessmentRequestedMessage`; el convertidor del relay escribe `OffsetDateTime` como número, por eso el outbox lleva este record). `eventId` = UUIDv5(intentId, `fraud.assessment.requested:<transactionId>`).
- Propiedades: `app.payments.pey.settled-event-types`, `app.payments.pey.dispatch.{enabled,interval-ms,batch-size,max-attempts}`.
- `PaymentOutboxPort` ya tiene adaptador real (`OutboxPaymentEvents`); se quitó el `unavailablePaymentOutbox` de `PaymentCasesConfig`.

## Pruebas (comandos y resultados reales)

| Qué | Comando | Resultado |
|---|---|---|
| Dominio (294 pruebas, incluye `WebhookProcessingServiceTest` 35, `FraudCompletedServiceTest` 20, `DeterministicIdsTest` 4, atomicidad parametrizada con 4 fallos a media transacción, idempotencia) | `mvn -o test -pl clinerya-payments/clinerya-payments-domain,clinerya-payments/clinerya-payments-infra -am` | dominio 294/0 fallos; infra 119/0 fallos |
| Contrato de eventos (`PaymentEventContractTest` 5, `OutboxPaymentEventsTest` 5): campos exactos de `confirmed`, ida y vuelta al record de A5/B10 con el convertidor real, `requested` contra el esquema de `docs/contracts/antifraud` y fixtures de `completed` | idem | verde |
| Listener, scheduler, config | idem | verde |
| Esquema (A base vacía, B filas previas, C reversión/reaplicación) | `PATH=<shim>:$PATH bash tools/migrations/payments_webhook_dispatch_schema_test.sh` (PostgreSQL real, base temporal) | todos PASS |
| JDBC IT contra PostgreSQL real (base temporal `b8b9_it_*`, creada y borrada por el script): camino completo hasta `PAID`, replay del mismo `webhook_id`, `completed` repetido, UNKNOWN por `intentId`, webhook antes del cobro, monto desconocido/distinto, pago duplicado, REVIEW/BLOCK, atomicidad (fallo a media transacción en B8 y en B9), 4 despachadores concurrentes sobre una fila, señales del antifraude | `PGHOST_IT=localhost PGPORT_IT=55432 PGUSER_IT=postgres PGPASSWORD_IT=<pw> bash tools/migrations/payments_b8_b9_it.sh` | `PaymentWebhookPipelineIT` 13/13 y `JdbcPeyWebhookInboxIT` 3/3, 0 fallos |
| Arquitectura | `mvn -o test -pl clinerya-app -am -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` | 15/15 |
| Migraciones | `python3 tools/migrations/check_migrations.py --base-ref CLINYA-2-impl` | OK, sin choques |

**RED → GREEN.** Cada pieza se escribió primero como prueba: los RED fueron de compilación (clases/campos inexistentes: `PeyWebhookFields` de 6 campos, `WebhookProcessingService`, `FraudCompletedService`, `OutboxPaymentEvents`) y, en el contrato, un RED de ejecución real: `PaymentEventContractTest` falló con «occurredAt debe ser ISO-8601» (el convertidor del relay emite `OffsetDateTime` numérico) → se creó `FraudAssessmentRequestedMessage` y quedó en verde. El IT falló una vez por un dato de siembra (`PAID` sin columnas de cobro, lo rechaza `ck_payment_intents_paid_has_amount`) y se corrigió la prueba.

**Mutación de sanidad.** Con `TransactionTemplateAtomic.run` convertido temporalmente en `work.get()` (sin transacción) fallaron 3 pruebas del IT (atomicidad de B8, atomicidad de B9 y concurrencia); se restauró el archivo y volvieron a pasar.

## No ejecutado

- Cobertura numérica: el proyecto no configura Jacoco; no se midió (no se declara el 80 %). Cobertura por diseño: cada rama del servicio de dominio tiene su prueba.
- Nada contra Pey, RabbitMQ real ni el servicio Python de antifraude (prohibido/no disponible): el consumo del `completed` se probó con los fixtures del contrato y el convertidor real, no con un broker.
- El IT no corre en el `mvn test` normal (necesita `PAYMENTS_IT_JDBC_URL`); se ejecuta con el script indicado.

## Discrepancias y dudas

1. `intentStatusAtWebhook` no admite `UNKNOWN` en el esquema antifraude: un intent `UNKNOWN` se informa como `ISSUED`.
2. Si el intent no tiene `expires_at`, `intentExpiresAt` usa `paidAt` (el esquema lo exige); un intent `EXPIRED` conserva `EXPIRED`.
3. B8/B9 emiten `payment.codi.suspended` al pasar a `REVIEW_REQUIRED` (para que A5 suspenda); confirmar con quien consume que lo desea.
4. No se verifica la cuenta/beneficiario del pago (plan §9 «cuenta»).
5. El `correlationEventId` del `completed` no se compara contra el `requested` guardado (solo idempotencia, clínica y estado `RISK_PENDING`), para no romper un nuevo `requested` de B12.
6. `PaymentCasesConfig`/`PaymentCasesConfigTest` (se quitó el fallback `unavailablePaymentOutbox`), `IntentSnapshot` (`withChargeId`, `withFailureReason`), `PeyWebhookFields`/`InboxEntry`/`PeyWebhookService`/`JacksonPeyWebhookPayloadReader`/`JdbcPeyWebhookInbox` (extensión compatible con `intentRef` y `paidAt`) y `docs/migraciones-payments.md` son archivos compartidos tocados.
7. Las filas de la bandeja previas a la migración no tienen `paid_at`: B8 las manda a revisión (`PAID_AT_UNKNOWN`) en lugar de inventar la fecha.
