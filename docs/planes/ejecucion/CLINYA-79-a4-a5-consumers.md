# CLINYA-79 / CLINYA-80 - A4 y A5: consumidores de eventos de pago en Automation (W2-C1)

Rama `CLINYA-79-a4-a5-consumers`, base `7a29a84`. Plan CLINYA-2 v4.19.

## 1. Tareas y commits

| Tarea | Commit | Contenido |
|-------|--------|-----------|
| A4 (CLINYA-79) | `bd474ed` | Consumidores `issued`, `suspended`, `failed`, `retry.rejected`; regla de adopcion; alerta `LATE_ISSUED_ON_TERMINAL_REQUEST`; accion de reintento; DTOs y claves; colas y listeners; JDBC (inbox + CAS de pago) |
| A5 (CLINYA-80) | HEAD de la rama (el commit que incluye este documento) | Consumidor `confirmed(n)`; `bookPaidHold`; `booking.failed(REQUEST_NOT_BOOKABLE)`; UUIDv5; cola y listener de `confirmed` |

### Diseno (resumen)
- Plantilla unica `PaymentEventService.consume(...)`: valida ids y `attemptNumber >= 1` (sin tocar el inbox si falla), `markConsumed` en la misma TX (inbox), lee la solicitud, toma el bloqueo del medico (`lockSchedule`, §6.1), relee y decide; CAS con guarda `status + active_attempt + active_intent_id IS NOT DISTINCT FROM`. Un CAS perdido en handlers que no reservan se relee y redecide (max 3) y despues lanza error tecnico (rollback con el inbox, redelivery).
- Adopcion (`PaymentAdoption`): intento mayor adopta; igual e intent nulo vincula; igual e igual intent aplica; menor u otro intent es no-op. `payment_event_adopted = TRUE` en todo evento aplicado.
- `failed` -> `PAYMENT_FAILED`, libera el hold y avisa; `suspended` solo avisa; `retry.rejected` con CAS correlacionado (intent y intento activos); `failed(REQUEST_EXPIRED)` con intento 1.
- Reintento (`RetryPaymentUseCase.retry`): una TX, bloqueo del medico, hold nuevo con start/end vigentes, nuevo `hold_id`, `activeAttempt = n + 1`, intent impuesto, nuevo `valid_until`, publica `payment.retry.requested`. Si el horario no esta libre se queda en `PAYMENT_FAILED` y avisa al paciente.
- `confirmed(n)` (A5): acepta desde `AWAITING_PAYMENT` (regla de adopcion) o `PAYMENT_FAILED` solo si `n == activeAttempt`. Reserva con `SlotBookingPort.bookPaidHold` (resultado tipado, no excepcion), CAS a `BOOKED` y `appointment.request.resolved(BOOKED)` por outbox (el paciente se entera solo despues de `BOOKED`). Todo `confirmed` que no pueda ser `BOOKED` publica `appointment.booking.failed(REQUEST_NOT_BOOKABLE)` (solicitud desconocida, expirada, rechazada, intento anterior, otro intent). Rechazos de agenda (`SLOT_TAKEN`, `START_IN_PAST`, `DOCTOR_INACTIVE`, `HOLD_RELEASED`, `HOLD_UNAVAILABLE`) -> `PAYMENT_BOOKING_FAILED` + `booking.failed` + aviso neutro, con commit de inbox + CAS + outbox. Errores tecnicos revierten todo.
- `booking.failed.eventId` = UUIDv5(namespace = intentId, nombre = `appointment.booking.failed`): un `confirmed` duplicado produce el mismo id.

## 2. Pruebas

Comandos ejecutados (JDK 21, offline):

```
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m
mvn -o test -pl clinerya-automation/clinerya-automation-domain -am     # BUILD SUCCESS
mvn -o test -pl clinerya-automation/clinerya-automation-infra -am      # BUILD SUCCESS (incluye core y clinerya-messaging)
mvn -o test -pl clinerya-app -am -Dtest='*ArchTest' -Dsurefire.failIfNoSpecifiedTests=false   # BUILD SUCCESS, 10 pruebas
```

| Modulo | Pruebas | Resultado |
|--------|---------|-----------|
| clinerya-core | 38 | 0 fallos |
| clinerya-messaging | 33 (incl. `DomainEventRoutingInventoryTest`, `EventTopologyTest`) | 0 fallos |
| clinerya-automation-domain | 479 (antes 371): +37 consumidores A4, +50 ejecuciones de carrera barrido/adopcion, +19 `confirmed` A5, +2 UUIDv5 | 0 fallos |
| clinerya-automation-infra | 116 (antes 105): SQL del CAS de pago, inbox JDBC, alerta, listeners y `@Transactional`, topologia con `TopologyVerifier`, `bookPaidHold` del adaptador | 0 fallos |
| ArchUnit (`*ArchTest` en clinerya-app) | 10 | 0 fallos (compila offline en este worktree) |

RED -> GREEN:
- A4: compilacion de pruebas con `cannot find symbol` (`ConsumedEventsPort`, `PaymentEventAlertsPort`, `PaymentEventService`, `JdbcConsumedEvents`, `PaymentEventListeners`, `LoggingPaymentEventAlerts`, `AutomationRabbitConfig.PAYMENT_*_QUEUE`) -> 458 dominio / 113 infra en verde.
- A5: compilacion de pruebas con `cannot find symbol` (`onConfirmed`, `bookedByPayment`, `paymentBookingFailed`, `DeterministicIds`, `PAYMENT_CONFIRMED_QUEUE`) -> 479 dominio / 116 infra en verde.

IT-12 cubiertos con dobles: (v), (vi), (vii), (viii) (`issued` tras barrido y luego `confirmed` -> `booking.failed`), (x), (xii), (xiii) y la carrera de N hilos barrido vs adopcion (`@RepeatedTest(40)` con 6 hilos de `issued`, exactamente un ganador; mas `@RepeatedTest(10)` del margen `M_barrido`). La cobertura no se midio con jacoco (no esta configurado): cada rama del servicio nuevo tiene al menos una prueba (estimacion por inspeccion).

## 3. Lo que NO se pudo ejecutar

- Sin Docker/PostgreSQL/RabbitMQ: las carreras reales de CAS y de bloqueo asesor contra PostgreSQL (IT-12 completo), el redelivery real del broker y los reintentos del contenedor (3 intentos, 5s/30s, DLX) NO se ejecutaron. El SQL de `compareAndSetPayment` y del inbox esta verificado solo por inspeccion de la sentencia con `JdbcTemplate` simulado.
- No se arranco el contexto Spring completo (wiring de beans `PaymentEventService`, listeners y `@Transactional`): solo reflexion sobre anotaciones y pruebas unitarias de configuracion.
- `DomainEventTopologyTest` de clinerya-app SI corre offline y FALLA en 2 de 3 pruebas, por diseno hasta la integracion (ver seccion 6, punto 1). No es una regresion de la logica sino de integracion.
- No se ejecuto `tools/migrations/check_migrations.py`: no hay migracion nueva (M5 ya trae `consumed_events` y las columnas).

## 4. Contratos para otros agentes

Eventos en `clinerya-core` (`com.jclinical.core.events`, sin PII, I9): `PaymentCodiIssuedEvent`, `PaymentCodiSuspendedEvent`, `PaymentCodiConfirmedEvent`, `PaymentCodiFailedEvent` (constante `REQUEST_EXPIRED`), `PaymentRetryRequestedEvent`, `PaymentRetryRejectedEvent`, `AppointmentBookingFailedEvent` (constante `REQUEST_NOT_BOOKABLE`). Claves en `DomainEventRoutingKeys`: `PAYMENT_CODI_ISSUED|SUSPENDED|CONFIRMED|FAILED`, `PAYMENT_RETRY_REQUESTED|REJECTED`, `APPOINTMENT_BOOKING_FAILED` (literales `payment.codi.*`, `payment.retry.*`, `appointment.booking.failed`).

Campos que Payments debe publicar (todos con `eventId`, `clinicId`, `requestId`, `intentId`, `attemptNumber >= 1`): `issued` (`expiresAt`), `suspended` (`reason`), `confirmed` (`amountCents` en centavos `long`, `paidAt`), `failed` (`reason`; `REQUEST_EXPIRED` con `attemptNumber = 1`), `retry.rejected` (`reason`). Todos con `occurredAt`.

Eventos que Automation publica: `payment.retry.requested` (`eventId, clinicId, requestId, intentId` impuesto, `holdId, doctorStaffId, attemptNumber = n + 1, depositCents, validUntil, occurredAt`) y `appointment.booking.failed` (`eventId` UUIDv5, `clinicId, requestId, intentId, attemptNumber, holdId` (nulo si la solicitud es desconocida), `reason, occurredAt`). B11 debe consumir `booking.failed` y deduplicar por `eventId`.

Colas de Automation (`EventQueues.consumerQueue`, DLX `jclinical.dlx`; la DLQ `payments.dlq` la declara B15): `automation.payment.codi.issued`, `.suspended`, `.failed`, `.confirmed` y `automation.payment.retry.rejected`. Payments debe declarar las colas de `payment.retry.requested` (B6b) y `appointment.booking.failed` (B11).

Puertos de Automation: `ConsumedEventsPort.markConsumed(UUID)`; `AppointmentRequestRepositoryPort.compareAndSetPayment(expected, expectedAttempt, expectedIntentId, next)`; `SlotBookingPort.bookPaidHold(...)` -> `PaidBooking` con `PaidBookingRejection`; `PaymentEventAlertsPort`; casos de uso `HandlePaymentEventsUseCase` y `RetryPaymentUseCase` (retry sin endpoint REST: lo expone A6).

## 5. Archivos tocados fuera del alcance directo

- `clinerya-core`: nuevos records de eventos y constantes en `DomainEventRoutingKeys` (necesario: DTOs y claves).
- `clinerya-automation-infra/pom.xml`: dependencia `clinerya-messaging` (necesaria para `EventQueues`/`TopologyVerifier`; accounting, inventory y notifications ya la usan).
- `AppointmentRequestServiceTest` (existente): se agrego `compareAndSetPayment` al fake `InMemoryRequests` porque el puerto crecio.
- No se toco `clinerya-agenda`, Payments, Cash, Python, migraciones ni el plan.

## 6. Discrepancias para el orquestador

1. `DomainEventTopologyTest` (clinerya-app) exige una cola enlazada por cada constante de `DomainEventRoutingKeys`. Fallan `payment.retry.requested` (la cola la declara B6b) y `appointment.booking.failed` (B11): ambos consumidores son de Payments. Pasara a verde al integrar esas colas; si se integra A4/A5 antes, esa prueba queda en rojo.
2. Agenda no tiene `bookPaidHold` (la ruta E8 de reservar un hold expirado pero pagado). El puerto trae un `default` que delega en `book(...)` y mapea `SlotNoLongerAvailableException` a `HOLD_UNAVAILABLE`: un `confirmed` con el hold ya vencido produce `booking.failed` (seguro pero conservador). Si Agenda agrega la ruta E8, se sobreescribe el default sin tocar el dominio.
3. `confirmed` desde `PAYMENT_FAILED`: el hold se libero en `failed`, asi que se toma uno nuevo (TTL de 1 minuto, se consume en la misma TX) antes de reservar; si el horario ya no esta libre -> `PAYMENT_BOOKING_FAILED` + `booking.failed(SLOT_TAKEN)`.
4. Interpretacion conservadora: en `BOOKED` y `PAYMENT_BOOKING_FAILED` se conserva `activeIntentId` para que un `confirmed` repetido del mismo intent sea no-op (sin falso `booking.failed`); uno de otro intent si publica `booking.failed`.
5. `issued` no avisa al paciente (el canal de las instrucciones de pago no esta definido en el plan); solo adopta/vincula.
6. El estado legado `ConversationState.ESPERANDO_PAGO` no se avanza al fallar el pago; el barrido de `PAYMENT_FAILED` tras T dias no esta implementado; el reintento no tiene endpoint REST (A6).
7. `payment.retry.requested` lleva campos extra (`clinicId`, `doctorStaffId`, `depositCents`) que el plan no enumera; el `retry.rejected` tambien deja `payment_event_adopted = TRUE`.
8. Cash tambien consume `payment.codi.confirmed` con su propia cola; no hay conflicto con `automation.payment.codi.confirmed`.
