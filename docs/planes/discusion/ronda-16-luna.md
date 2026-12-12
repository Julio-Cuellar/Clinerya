# Discusión ronda 16 (Luna 6)

## A. Verificación

**N-25 queda cerrado.** El plan vincula el `validUntil` del reintento con el `expires_at` del hold nuevo y especifica `HoldInfo(holdId, expiresAt)` para conservar ese dato (§8, línea 189). Esto corrige el contrato actual: `SlotBookingPort.hold` devuelve solo un `UUID` y el adaptador extrae solo `.id()` (`clinerya-automation/clinerya-automation-domain/src/main/java/com/jclinical/automation/domain/ports/out/SlotBookingPort.java:13`; `clinerya-automation/clinerya-automation-infra/src/main/java/com/jclinical/automation/infra/adapters/out/crossmodule/SlotBookingAdapter.java:29-31`, en `origin/integraciones-y-pruebas`).

**N-26 y C-1/C-2 quedan cerrados con el residual explícito.** I12 y A4 ya comparten un único predicado del barrido: estado `AWAITING_PAYMENT`, `payment_event_adopted = FALSE` y vencimiento de `valid_until + M_barrido` (plan: líneas 54 y 206). La parte antigua que usaba `active_intent_id IS NULL` fue sustituida; los casos de IT-12 (ii), (vi) y (vii) ahora son alcanzables (línea 206).

La definición de `payment_event_adopted` basta para ordenar el barrido frente a la adopción si A4 actualiza la bandera y el estado en el mismo CAS/transacción: la carrera se serializa sobre la fila de la solicitud. La bandera queda en `FALSE` al reiniciar el intento mediante el CAS de reintento; los eventos adoptados, incluidos `suspended`, la ponen en `TRUE` (líneas 134 y 206). La especificación debería conservar esa atomicidad en implementación; no encontré una contradicción de diseño que amerite otro hallazgo alto.

El residual de N-26 sigue permitiendo que, tras superar `T_entrega` o caer en `dead`, se libere el hold mientras el QR todavía se puede cobrar. Lo acepto como residual acotado: si llega el pago, F-01 requiere `booking.failed(REQUEST_NOT_BOOKABLE)` y un caso con disposición contable; las alertas de DLQ y de `issued` pendiente hacen visible el atraso (línea 54). Es una exposición operativa real, pero el plan ya especifica el destino del dinero y el seguimiento; no la elevo a hallazgo nuevo.

**O-7 queda coherente con §6.1 y E13.** La renovación al aceptar toma el bloqueo del médico, el hold y después la solicitud, en el orden global indicado (líneas 163-166); E13 establece que no revive holds vencidos ni acorta su expiración (línea 157). El código actual crea holds de 24 horas y considera activo uno solo mientras `expiresAt` sea posterior a `now` (`AppointmentRequestService.java:36`; `SlotHold.java:31-33`, en `origin/integraciones-y-pruebas`). El plan renueva durante la transición de aceptación a `AWAITING_PAYMENT`, así que no presupone una renovación posterior a esa transición.

**Cambio O-3 — sin fila en `payment_intents`:** no veo que por sí mismo rompa `(appointment_request_id, attempt_number)`, `activeIntentId`, I4/I6 o B11/B12. La ruta usa `consumed_commands` para deduplicar y una identidad sintética estable para que Automation aplique sus guardas; no requiere insertar un intent real. No puedo verificar en el código el nuevo contrato de Payments/A4 porque es trabajo futuro del plan.

Sí queda una inconsistencia pendiente: la ruta sintética de `failed` no declara `attemptNumber` (§4, línea 96), aunque A4 exige ese campo en todos los eventos y usa el número para adoptar o descartar eventos (§8, línea 206). Sin ese dato Automation no puede aplicar las reglas monotónicas de intento de forma definida.

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

**N-27 — ALTA: el `failed` sintético de `REQUEST_EXPIRED` no especifica `attemptNumber`.**

La fila de §4 emite `payment.codi.failed` con `requestId`, `intentId = UUIDv5(eventId)` y motivo, pero omite `attemptNumber` (plan, línea 96). A4 requiere `attemptNumber` para cada evento y decide por comparación con `activeAttempt` (línea 206).

**Escenario de falla:** un `request.resolved` inicial llega vencido mientras la solicitud sigue en `AWAITING_PAYMENT`. Payments emite el fallo sintético; Automation no puede saber si debe adoptarlo como intento 1 o descartarlo como evento viejo. Eso deja indefinido el CAS que debe llevar la solicitud a `PAYMENT_FAILED`, y por tanto puede impedir el reintento legítimo.

**Cambio propuesto:** en §4, fila de `request.resolved` vencido, incluir `attemptNumber = 1` en el `failed` sintético y especificar que esta ruta corresponde exclusivamente al intento inicial. Mantener la guarda de A4 por `intentId` y número de intento.

## C. Posición sobre el cambio de diseño y O-7

- **O-3:** acepto que el comando/evento vencido no cree una fila en `payment_intents`, condicionado a que `failed` incluya el `attemptNumber` definido en N-27. La deduplicación por `consumed_commands` y la identidad determinista permiten no depender de un intent inexistente; no veo una ruptura inherente de las reglas de adopción o unicidad.
- **O-7:** acepto la renovación del hold a `now + ventana_de_pago`, con valor inicial configurable de 30 minutos y sin acortarlo. El orden de bloqueos y E13 la soportan.
- **N-26:** acepto el residual descrito con F-01 y alertas; queda cerrado con matiz operativo.

## D. Cierre

No doy acuerdo todavía: queda abierto N-27, por el `attemptNumber` ausente en el `failed` sintético.

## G. Veredicto

VEREDICTO: DESACUERDO (1 abiertos: N-27)