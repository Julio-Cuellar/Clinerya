# Discusión ronda 6 (Luna 6)

## A. Estado

| id | estado | razón / texto exacto si no cierra |
|---|---|---|
| R-01 | RESUELTO | E14 elige bindings explícitos, fija la cola temporal con alerta y replay, aparta tras N fallos y reserva `break` para una caída global. El esquema ya tiene `dead_at` y el store implementa `markDead` (`origin/integraciones-y-pruebas:clinerya-app/src/main/resources/db/migration/V56__domain_event_outbox.sql:20`; `origin/integraciones-y-pruebas:clinerya-messaging/src/main/java/com/jclinical/messaging/outbox/JdbcOutboxStore.java:61-65`). La prueba debe iterar constantes de routing key; `DomainEventRoutingKeys` también contiene dos constantes de exchange (`:8-9`), que no son routing keys. |
| R-07 | PARCIAL | `PAYMENT_REQUIRED` y la exclusión de `patientId` están incorporados, pero A1 no deja claro que el puerto devuelve ese ID: la redacción asocia el puerto al teléfono (`plan-clinya-2-v4.md:185`). **Texto exacto para cerrar:** «El evento NO lleva `patientId` (I9/§9). B6 obtiene `patientId` y el teléfono mediante un puerto de lectura propiedad de Automation, invocado solo con `requestId`; Automation lee sus propios datos y Payments no accede a sus tablas. `holdId`, `doctorStaffId` y `depositCents` sí viajan en el evento». |
| R-08 | RESUELTO | M4 completa enum, DTO, mapper, nullabilidad PEY y puerto de sistema; `patient_id` sigue obligatorio y B10 lo obtiene por referencia. CODI queda excluido del efectivo (`plan-clinya-2-v4.md:131`). |
| R-09 | RESUELTO | E8 exige inicio futuro para `bookPaidHold`, no revive holds liberados/consumidos y conecta los fallos posteriores al pago con el tratamiento de booking fallido (`plan-clinya-2-v4.md:148`). |
| R-14 | RESUELTO | Quedaron fijados tope 20 y criterio provisional p95 < 5 s con cola pendiente < 50; medirlo en Gate 2 y no aumentar lote hasta cumplirlo es una decisión expresa (`plan-clinya-2-v4.md:154`). |
| N-16 | RESUELTO | Se conserva `UNKNOWN` ante resultado ambiguo de Pey; cualquier pago sobre `CANCELLED` se registra en ledger y abre caso `LATE_CANCELLED`, sin confirmar la cita (`plan-clinya-2-v4.md:98, 116`). M-unknown mantiene ese intent bloqueando reemisiones. |
| N-17 | PARCIAL | Se exige `booking.failed` para cualquier fallo tras `PAID`, pero falta asegurar que ese evento sobreviva al rollback de la TX de booking. **Texto exacto para cerrar:** «A5 convierte el rechazo en un resultado de negocio que permite confirmar inbox y outbox de `booking.failed`, o persiste el evento en una TX independiente después de revertir el booking. El ACK ocurre solo después de confirmar el evento; IT prueba una cita pasada, el caso resultante y la redelivery». |

## B. Mis dos decisiones

**R-01:** bindings explícitos es una decisión sólida y evita depender de política o redeclarar el exchange. La cola de `domain.unconsumed` sirve de buzón temporal: los 7 días y el límite no son archivo permanente, así que el replay debe ocurrir antes de que venza o se llene.

**R-07:** el puerto Payments→Automation por `requestId` respeta la regla 1.6 si Automation implementa la lectura desde sus propios datos y Payments no lee sus tablas ni crea FK. El puerto puede devolver PII internamente; `patientId` no debe pasar al evento, logs ni errores.

## C. Hallazgos nuevos (solo CRÍTICA/ALTA)

- **N-18 · ALTA — Evento de fallo de un intento anterior afecta al reintento.** Si un `payment.codi.failed` retrasado llega después de iniciar un intent nuevo, A4 solo describe CAS `AWAITING_PAYMENT→PAYMENT_FAILED` y liberación del hold; no condiciona el CAS al `intentId` vigente. Por I6 no se puede asumir orden. El evento viejo podría cerrar el intento nuevo y liberar su hold. Añadir guardia `activeIntentId = event.intentId` (o intento equivalente) antes de mutar estado/hold. Citas: `docs/planes/plan-clinya-2-v4.md:48, 94, 201`.

- **N-19 · ALTA — Un fallo de cita pasada puede revertir también la notificación de conciliación.** E8 pone inbox, booking y outbox en una TX; D-3/A5 requieren publicar `booking.failed` ante cualquier fallo. En el código actual, una cita pasada lanza `IllegalArgumentException` y el adaptador solo traduce `SlotUnavailableException`; si A5 propaga ese fallo por la TX compartida, también revierte el inbox/outbox y no queda caso aunque el pago esté confirmado. Citas: `docs/planes/plan-clinya-2-v4.md:148, 171, 202`; `origin/integraciones-y-pruebas:clinerya-agenda/clinerya-agenda-domain/src/main/java/com/jclinical/agenda/domain/service/AppointmentService.java:499-502`; `origin/integraciones-y-pruebas:clinerya-automation/clinerya-automation-infra/src/main/java/com/jclinical/automation/infra/adapters/out/crossmodule/SlotBookingAdapter.java:48-53`.

## D. Riesgo residual

`domain.unconsumed` sigue siendo temporal: un retraso de alerta o replay puede dejar vencer o descartar un evento ya aceptado por Rabbit.

## G. Veredicto

VEREDICTO: DESACUERDO (4 abiertos: R-07, N-17, N-18, N-19)