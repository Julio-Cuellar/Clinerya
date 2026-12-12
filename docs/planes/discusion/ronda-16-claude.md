# Discusión ronda 16 (segundo agente Claude)

> Registro condensado por el Claude principal del informe entregado por el segundo agente Claude (solo lectura). Conserva hallazgos, observaciones, posturas y veredicto.

## A. Verificación (resumen)

v4.16 cierra N-25, C-1 y la parte de C-2 sobre el predicado único; N-26 queda bien tratado como residual. Quedan dos huecos: C-4 (propio de v4.16) y C-3 (alcance previo que ninguna ronda había tocado).

- **«Sin fila en `payment_intents»` (O-3):** no toca `(appointment_request_id, attempt_number)`, el índice de intent vivo ni `source_event_id`; la deduplicación pasa a `consumed_commands(command_id = eventId)`, seguro solo si la creación normal también inserta ahí (B6 debe hacer primero `INSERT … ON CONFLICT` y decidir la caducidad después). La adopción de A4 funciona con `attemptNumber = 1`; el plan no lo declaraba (§4 fila 96). La reemisión de `failed` debe usar un `eventId` determinista. La frase de N-21 («solo `ISSUE_FAILED`/`CLOSED`») necesita la excepción. B11/B12 no ven la solicitud: correcto. Conviene `request_id` y `reason` en `consumed_commands`.
- **`payment_event_adopted`:** FALSE en la entrada a `AWAITING_PAYMENT` y en el CAS de reintento, correcto. Falla el TRUE: M5 dice «al adoptar», pero en un reintento el comando ya fijó `activeIntentId`, así que el primer evento cae en «igual y mismo `intentId` → se aplica», que no es adopción (C-4).
- **Renovación de A1 (O-7):** compatible con §6.1 y E13 (el CAS `PENDING→AWAITING_PAYMENT` va después del `renewHold` en la misma TX). `ventana_de_pago` es un piso por el `max`; el rechazo de `renewHold` por milisegundos debe mapearse a «la solicitud venció»; falta TTL del hold del reintento y validación de configuración.
- **Residual de N-26:** acepta sin otro mecanismo (la alternativa Automation→Payments se descartó en rondas 9–10). `T_entrega` y la holgura necesitan valor numérico; la alerta de antigüedad no puede calcularla Automation, sino sobre outbox `payment.*` y DLQ; `M_barrido` como configuración compartida.
- **Texto sustituido:** «el barrido de B12 cubre `AWAITING_PAYMENT`…» obsoleto; la regla N-20 es incompatible con que el comando fije `activeIntentId`; §14.13, §14.14 y §14.15 describen mecanismos sustituidos.

## B. Hallazgos nuevos

### C-3 — ALTA: `OPTIONS_PROPOSED → chooseOption` agenda sin anticipo
El plan modela el anticipo solo en `PENDING→AWAITING_PAYMENT`. En el código, `chooseOption` llama a `booking.book(...)` sin política de anticipo (`AppointmentRequestService.java:100-116`; `ConversationService.java:368-377`; `ChooseProposalTool.java:59`). Escenario: con anticipo obligatorio el médico propone otros horarios, el paciente elige y queda agendado sin pagar (viola el criterio 3 de §1.2); igual en reprogramaciones. Cambio propuesto: camino `OPTIONS_PROPOSED→AWAITING_PAYMENT` en A1, E10/§4, IT y A5; decidir si el anticipo aplica a reprogramaciones.

### C-4 — ALTA: `payment_event_adopted` no pasa a TRUE en reintentos
Con la lectura literal de M5/A4 la bandera nunca cambia en un reintento; `valid_until` no se mueve cuando `renewHold` alarga el hold. Escenario con entrega normal: QR de 30 min emitido en un reintento, `issued` aplicado, la bandera sigue en FALSE, el barrido expira la solicitud y libera el hold con el QR vivo; el paciente paga a los 40 min y recibe `booking.failed` más un caso de reembolso. Cambio propuesto: TRUE en el mismo `UPDATE` de todo evento aplicado al intento activo; acotar la regla N-20; fijar `activeAttempt` inicial; IT (x).

## Observaciones no bloqueantes

O-A excepción a N-21; O-B `attemptNumber = 1`; O-C dedupe antes que caducidad; O-D `eventId` determinista; O-E valor numérico de `T_entrega` y alerta sobre outbox/DLQ; O-F `M_barrido` como configuración compartida; O-G `request_id` y `reason`; O-H quitar la frase de B12 y marcar los §14.x sustituidos; O-I TTL del hold del reintento = `ventana_de_pago` con validación.

## C. Posición sobre los cambios de diseño

- **O-3:** acepta, condicionado a O-A, O-B, O-C y O-D.
- **O-7:** acepta con matices (piso por el `max`, orden de bloqueos, mapeo del rechazo, TTL del reintento, validación de configuración, extender al camino de opciones).
- **Residual de N-26:** acepta con los matices indicados.

## D. Cierre

Dos objeciones: C-3 y C-4, ambas con corrección acotada. Sin objeciones sobre N-25, N-26, C-1, C-2, O-2, O-4, O-5, O-6 ni sobre O-3 con las condiciones. Las observaciones O-A…O-I no bloquean.

## G. Veredicto

VEREDICTO: DESACUERDO (2 abiertos: C-3, C-4)
