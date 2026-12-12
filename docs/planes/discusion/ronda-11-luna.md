# Discusión ronda 11 (Luna 6)

## A. N-20 y N-21

- **N-20: RESUELTO.** `payment_intents.id` es la PK y `attempt_number` y la unicidad por solicitud/intento son restricciones separadas; no hay conflicto de esquema con el `intentId` que genera Automation. El `source_event_id` y la llave de idempotencia del comando también son independientes: el plan los usa para identificar el evento, mientras el `intentId` identifica el intent (`clinerya-app/src/main/resources/db/migration/V20261209_2100__payments_intents_and_fraud_reviews.sql:12,23,52-53`; `docs/planes/plan-clinya-2-v4.md:94,128,201`). Con el ID fijado antes del comando, los eventos del intento coinciden con el vínculo activo.
- **N-21: NO RESUELTO.** La secuencia `suspended` → `CLOSED` o `ISSUE_FAILED` sí puede procesarse desde `AWAITING_PAYMENT`: conserva el vínculo y luego `failed` puede coincidir con el intent activo. También, una reentrega del mismo evento `rejected` queda cubierta por I6. Pero la respuesta al rechazo exige un CAS «sin intent asociado», aunque Automation fija `activeIntentId` antes de emitir el comando (`docs/planes/plan-clinya-2-v4.md:48,201`).

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

- **N-21 — ALTA: el rechazo del reintento no tiene un CAS realizable y correlacionado.** Escenario: Automation fija `activeIntentId` y `activeAttempt`, Payments rechaza el comando por el índice de intent vivo y emite `payment.retry.rejected`. Si «sin intent asociado» significa `activeIntentId IS NULL`, el CAS no puede pasar y la solicitud queda en `AWAITING_PAYMENT` con el hold nuevo sin liberar. Si se relaja esa guarda, el evento —que no incluye `intentId`— no permite distinguir con seguridad un rechazo tardío frente a un `issued` del mismo intento. Hay que definir la correlación y la guarda del rechazo antes de dar N-21 por resuelto (`docs/planes/plan-clinya-2-v4.md:201`).

El intent suspendido conserva el vínculo y queda bajo conciliación de B12; B11 abre el caso. El plan limita el barrido de `AWAITING_PAYMENT` a solicitudes sin intent vivo, así que no encuentro un hallazgo ALTA de abandono sin dueño en ese escenario (`docs/planes/plan-clinya-2-v4.md:201`).

## C. Cierre

N-20 queda resuelto. N-21 sigue abierto por el tratamiento de `payment.retry.rejected`; las reglas de `suspended` y del `failed` terminal posterior son coherentes, pero no corrigen ese CAS.

## G. Veredicto

VEREDICTO: DESACUERDO (1 abiertos: N-21)