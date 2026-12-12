# Discusión ronda 8 (Luna 6)

## A. N-18

**PARCIAL; permanece abierto.** La comparación protege cuando Automation ya observó el intento 2: si `issued(2)` se procesa antes que `failed(1)`, el primero adopta `intentId/attemptNumber` y el segundo queda como no-op. Un `confirmed(1)` también queda descartado después de esa adopción. (§14.7:424; §8:201)

Pero I6 no garantiza orden de entrega. Payments puede tener emitido el intento 2 mientras Automation aún conserva `activeAttempt=1`; en ese intervalo, `failed(1)` todavía coincide con el vínculo activo y puede marcar `PAYMENT_FAILED`, liberar el hold y notificar el fallo. Cuando llegue `issued(2)`, el plan dice que se adopta y aplica, pero no define cómo recupera el estado ni el hold. Un `confirmed(2)` posterior podría entonces no completar la reserva, cuyo CAS exige `AWAITING_PAYMENT`. (§1:48; §6.1:159-163; §6:148; §8:201)

La migración `V20261209_2100__payments_intents_and_fraud_reviews.sql` define `attempt_number` (línea 23), comenta que cada reintento es una fila nueva con número `+1` (líneas 9-10) y ya aplica el índice único `(appointment_request_id, attempt_number)` (líneas 50-53). Eso evita dos intents con el mismo número; el índice por sí solo no garantiza el incremento monotónico. Por tanto, `activeAttempt` es el máximo observado por Automation y puede ir temporalmente detrás del intento que Payments ya creó. El plan debe cubrir ese desfase antes de permitir que `failed(1)` libere efectos que el intento 2 podría necesitar. (§8:201)

Un pago del intento anterior que llegue después de `ISSUE_FAILED` o `CLOSED` debe registrarse como `LATE`, abrir caso y no cambiar el estado; `CLOSED` es terminal también para webhooks. En ese escenario el plan no debe emitir `confirmed`. (`docs/planes/plan-clinya-2-v4.md:117`)

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

Ninguno nuevo. N-18 sigue abierto por el orden de entrega descrito arriba.

## C. Cierre

El plan sigue en discusión; §14.7 ya registra pendientes externos de Legal, Contabilidad, Pey y Seguridad, además de N-18. (`docs/planes/plan-clinya-2-v4.md:424-426`)

## G. Veredicto

VEREDICTO: DESACUERDO (1 abierto: N-18)