# Discusión ronda 15 (segundo agente Claude)

> Registro condensado por el Claude principal del informe entregado por el segundo agente Claude (revisor independiente, solo lectura). Conserva los hallazgos, las observaciones, las posturas y el veredicto; omite el desarrollo línea por línea.

## A. Verificación de N-23 y N-24

El diseño de fondo es correcto: una sola cota (`validUntil = expires_at` del hold, sin margen), la barrera real en `renewHold` (la expiración no se persiste: `SlotHold.java:23-33`) y un único `M_barrido`. Las citas de código de §14.15 coinciden. Sin contradicción entre I12, E13 y las filas nuevas de §4.

Respuestas a los puntos pedidos:
1. **«El barrido no puede expirar una solicitud con emisión en vuelo»:** sólido hacia atrás (si `renewHold` tiene éxito, `now ≤ validUntil`; PRE_QR + Pey + N de B12 caben en `M_barrido`). No puede garantizar la entrega de `issued/failed/suspended` a Automation (al-menos-una-vez sin cota: `RabbitListenerRetryConfig.java:28-35` agota 3 intentos con backoff 5 s y 30 s; E14 aparta como `dead`). Si falla, degrada a F-01 (no hay dinero sin caso). La frase «no puede» está sobredeclarada. La adopción por `attemptNumber` y el barrido son CAS sobre la misma fila: se serializan.
2. **Reintento A4:** hallazgos reales C-1 y C-2.
3. **Intent directo en `ISSUE_FAILED`:** no rompe unicidades, pero `V20261209_2100__payments_intents_and_fraud_reviews.sql:14-21` exige `patient_id`, `patient_hmac`, `channel`, `doctor_staff_id` y `amount_cents > 0` NOT NULL, y el contrato PRE_QR lleva `patientUnpaidIntents24h` (O-3).
4. **`HOLD_EXPIRED`/`REQUEST_EXPIRED` y `failed`:** coherentes con N-21. Falta aclarar que si la solicitud sigue `AWAITING_PAYMENT`, `failed(REQUEST_EXPIRED)` la adopta y pasa a `PAYMENT_FAILED`; «no-op por CAS» solo vale tras el barrido.
5. **IT-12 (i)–(v):** ejecutables salvo (ii) (estado previo inalcanzable, C-2). (iii) requiere un `Clock` mutable compartido o un hook entre PRE_QR y `renewHold`.
6. **Texto contradictorio:** la fila A4 conserva dos definiciones del umbral del barrido (C-1). B6 dice «antes de crear el intent» y B6b no menciona `validUntil`/`REJECTED_EXPIRED` (editorial). §14.14 conserva «`validUntil + margen`» (cubierto por el banner de §14). Gate 1 dice «IT-12a (DST)» aunque IT-12a incluye también E4, E5 y E14 (previo a v4.15, no bloqueante).

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

### C-1 — ALTA: dos definiciones del umbral del barrido; `validUntil` sin fuente ni columna
- La fila A4 dice «`now > validUntil + M_barrido`» y, más adelante en la misma celda, conserva la frase de F-01 («antigüedad mayor que PRE_QR + `renewHold` + timeout total de Pey + umbral N + margen») sin definir desde cuándo se mide. Un implementador que lea la segunda barre unos segundos después de entrar en `AWAITING_PAYMENT` y reabre N-23. Contradice I12 («un único margen»).
- `validUntil` se usa en el evento, en el comando de reintento y en el predicado del barrido, pero M5 no tiene columna `valid_until`; `SlotBookingPort.hold` devuelve solo `UUID` (`SlotBookingPort.java:13`) y el adaptador descarta `expiresAt` con `.id()` (`SlotBookingAdapter.java:31`); la solicitud solo guarda `createdAt` + 24 h. Obtenerlo exige cambiar un puerto entre módulos (reglas 1.5/1.3).
- Cambio propuesto: una sola definición del barrido (`UPDATE … WHERE status = AWAITING_PAYMENT AND <predicado> AND now > valid_until + M_barrido`); columna `valid_until` en M5 y fila A1; ampliar `SlotBookingPort` (`holdId` + `expiresAt`) dentro del paquete 1.3 (1); el comando de reintento lleva `validUntil` = `expires_at` del hold nuevo; `M_barrido` como propiedad definida en Payments y leída por Automation.

### C-2 — ALTA: con `active_intent_id IS NULL` el barrido nunca toca un reintento; IT-12 (ii) inalcanzable
- En el reintento, Automation fija `activeIntentId` al id propuesto en la TX del CAS, antes de que exista un intent; el barrido exige `active_intent_id IS NULL` y dice que una solicitud con intent vinculado nunca se barre. Entonces IT-12 (ii) no se puede montar, y si el comando se pierde (`dead`) la solicitud queda atascada en `AWAITING_PAYMENT` sin aviso (B11/B12 no la ven).
- Cambio propuesto: predicado «ningún evento de pago del intento activo ha sido adoptado» (`payment_event_adopted BOOLEAN`); IT casos nuevos (vi) carrera barrido vs adopción, (vii) comando perdido, (viii) `renewHold` con `expires_at == now` rechaza; aclarar que `retry.rejected` es no-op tras el barrido y devuelve a `PAYMENT_FAILED` si la solicitud sigue esperando.

## Observaciones MEDIA/BAJA (no bloquean)

- **O-1.** Reformular I12 (la garantía vale dentro de la holgura de entrega) y añadir una métrica/alerta de antigüedad del `issued` pendiente.
- **O-2.** El caso (iii) debe correr en IT-12a (antes de Gate 1): es una barrera de seguridad previa al primer cobro real.
- **O-3.** La fila directa `REQUEST_EXPIRED` necesita definir columnas NOT NULL y su origen, excluirse de `patientUnpaidIntents24h`/señales de velocidad (replays de DLQ del mismo paciente inflarían `EXCESSIVE_UNPAID_INTENTS_24H`) y qué hace el listener si el puerto de Automation falla.
- **O-4.** `renewHold` debe fijar `expires_at = max(actual, now + qr_ttl + margen_QR)` y nunca acortar.
- **O-5.** `releaseHoldsOf` (`AppointmentRequestService.java:258-264`) solo libera `holdId` en `PENDING`; el barrido de `AWAITING_PAYMENT` debe liberarlo.
- **O-6.** `M_barrido` cuenta dos veces `renewHold` + Pey (N de B12 ya los incluye): conservador e inocuo; basta una nota.
- **O-7.** Si el médico acepta cerca del fin del hold de 24 h (`AppointmentRequestService.java:36`), `validUntil` queda a segundos y el flujo termina en `ISSUE_FAILED(HOLD_EXPIRED)`. Previo a v4.15; conviene decidir si A1 extiende el hold al pasar a `AWAITING_PAYMENT`.

## C. Posición sobre los puntos arbitrados

1. **Matiz de N-24:** acepta la decisión. Precisa que el hallazgo no era solo editorial: v4.14 decía a la vez «se registra el intent en `ISSUE_FAILED`» y «antes de crear el intent», una contradicción real sobre si se crea fila e idempotencia. ALTA justificada; v4.15 la resuelve salvo O-3.
2. **B3-spike como go/no-go:** acuerdo. Pide que B6 lo liste en «Depende de», que la salida del spike tenga responsable y una lista mínima de respuestas (`paidAt` firmado, `getCharge` por referencia, idempotencia, vigencia máxima del QR, secreto por cuenta) y que el criterio «no-go» nombre quién opera `UNKNOWN`/`REVIEW_REQUIRED` manualmente.
3. **No simplificar mecanismos:** acuerdo (inboxes de módulos distintos, `attemptNumber` + guarda de `activeIntentId`, cinco eventos con efectos distintos). La única simplificación es de redacción: extraer A4 y E8 a su propia sección.

## D. Cierre

Dos objeciones restantes (C-1 y C-2), con cambios acotados y mecánicos sobre §5 (M5), §6 (E10), §8 (A1, A4) e I12. Sin contradicción de fondo con I3, I6, I11, E8, E10, E13, B12 ni N-21. Si el Claude principal aplica C-1 y C-2 como se describen, no necesita otra ronda de su parte; O-1…O-7 quedan a criterio del editor.

## G. Veredicto

VEREDICTO: DESACUERDO (2 abiertos: C-1, C-2)
