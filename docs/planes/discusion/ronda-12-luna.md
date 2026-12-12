# Discusión ronda 12 (Luna 6)

## A. N-21

**RESUELTO.** El rechazo ya tiene un CAS realizable: Payments no crea el intent propuesto y Automation exige estado, `intentId` y `attemptNumber` coincidentes antes de liberar el hold y volver a `PAYMENT_FAILED` (`docs/planes/plan-clinya-2-v4.md:201,459`).

(a) Un replay del mismo comando no debe volver a evaluarse tras desaparecer el intent vivo: I6 exige que cada consumidor deduplique por `eventId` y llave de negocio, también en replay desde DLQ; el comando de reintento tiene su propia llave de idempotencia (`docs/planes/plan-clinya-2-v4.md:48,94`). El `payment.retry.rejected` ya consumido también queda como no-op si se reentrega, por I6 y por el CAS de Automation (`docs/planes/plan-clinya-2-v4.md:201`). El plan prueba la reentrega del rechazo y contempla replay genérico; no nombra explícitamente el replay del comando original después de liberarse el índice (`docs/planes/plan-clinya-2-v4.md:201,272`).

(b) `UNKNOWN`, `EXPIRED`, `CANCELLED` y `REVIEW_REQUIRED` producen `suspended`: conservan el vínculo y el hold mientras sigue la conciliación; no habilitan un reintento. `failed` solo se emite al probar `ISSUE_FAILED` o `CLOSED`, y un pago posterior sobre un intent terminal se registra como `LATE` con caso (`docs/planes/plan-clinya-2-v4.md:97-110,117,201`). Así, la reconciliación de un intento anterior en curso no compite con un reintento válido.

(c) El contrato es coherente en lo sustantivo: §4 fija cuándo puede iniciarse un reintento y qué estados siguen bloqueando; A4 define `failed`, `suspended`, `retry.requested` y `retry.rejected`; A5 define `booking.failed`; el paquete 1.3 incluye los cinco eventos (`docs/planes/plan-clinya-2-v4.md:94,98-110,148,201-202,218`). Las pruebas nombran el CAS y reentrega de `retry.rejected`, los límites de reintento para `UNKNOWN`/`CANCELLED` y el caso/redelivery de `booking.failed` (`docs/planes/plan-clinya-2-v4.md:148,201,272`). Nota registral: §14.10 enumera solo tres de los cinco, aunque el paquete de autorización sí incluye los cinco (`docs/planes/plan-clinya-2-v4.md:451,218`); no cambia la garantía ni el alcance autorizado.

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

Ninguno.

## C. Cierre

N-21 queda resuelto bajo I6: tanto el replay del comando rechazado como la reentrega de su respuesta son idempotentes. No quedan hallazgos nuevos CRÍTICA/ALTA.

## G. Veredicto

VEREDICTO: ACUERDO

Con este cierre, el paquete 1.3 (5) de B14, M-casos, B10–B12, A3–A5 y sus eventos queda listo para autorización e implementación; el reintento automático de A6 tiene autorización aparte (paquete 6) y puede diferirse a operación manual. El plan aún figura como borrador pendiente de N-21, así que su registro debe actualizarse antes de aprobarlo formalmente. La integración depende de validar con Pey idempotencia, consulta y datos firmados; el cobro a pacientes reales depende además del dictamen legal, la disposición contable probada y su autorización de despliegue (`docs/planes/plan-clinya-2-v4.md:3,191,212,218,254`).