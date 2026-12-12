# Discusión ronda 15 (Luna 6)

## A. Verificación de N-23 y N-24

**N-23 y N-24 quedan cerrados en lo esencial.** I12 y E13 fijan `validUntil` como el vencimiento original del hold y ponen la barrera autoritativa en `renewHold`; la ruta de §4 también clasifica un rechazo por hold vencido como `ISSUE_FAILED/HOLD_EXPIRED`, antes de llamar a Pey. Esto concuerda con el código de Agenda en la rama indicada: un hold `ACTIVE` cuyo `expiresAt` ya pasó se considera inactivo, aunque el estado no se persista como vencido ([SlotHold.java:31-33](clinerya-agenda/clinerya-agenda-domain/src/main/java/com/jclinical/agenda/domain/model/SlotHold.java); [OnlineBookingService.java:123-127](clinerya-agenda/clinerya-agenda-domain/src/main/java/com/jclinical/agenda/domain/service/OnlineBookingService.java)). No puedo verificar `renewHold` en el código: el plan lo propone como trabajo futuro.

La fila para `request.resolved` vencido resuelve la ambigüedad de N-24: crea directamente un intent terminal, con unicidad por `source_event_id`, sin PRE_QR ni llamada a Pey (§4, línea 96). La fila de reintento vencido consume el comando y emite `retry.rejected` sin crear intent (§4, línea 97). `HOLD_EXPIRED` también es coherente con la regla de emitir `payment.codi.failed` solo desde `ISSUE_FAILED` o `CLOSED` (A4, línea 206; §4, líneas 100-101): la llamada a Pey aún no ocurrió, así que no hay cargo que conciliar. El CAS de A4 evita que el fallo cambie una solicitud que ya venció.

La inserción terminal por `request.resolved` no contradice por sí misma las unicidades: el replay del mismo evento recupera la fila por `source_event_id` y el estado `ISSUE_FAILED` no bloquea el índice de intent vivo (§4, líneas 95-96). La especificación no explica qué hacer ante dos eventos distintos para la misma pareja solicitud/intento, pero no veo base suficiente para elevar ese caso a hallazgo crítico o alto.

Los casos IT-12 (i)–(iv) dan pasos y aserciones concretas para replay, rechazo, frontera temporal y deduplicación. El caso (v) expresa el resultado esperado, pero depende de que `M_barrido` acote efectivamente toda la entrega hasta Automation; ese límite sigue abierto como N-26.

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

**N-25 — ALTA: el `validUntil` del reintento no queda ligado al hold nuevo.**

A4 exige que Automation tome un hold nuevo y emita `payment.retry.requested`, pero no define que el `validUntil` de ese comando sea el `expires_at` de ese hold nuevo (línea 206). En cambio, §4 rechaza el comando si `now > validUntil` (línea 97), e I12 define la cota como el vencimiento del hold de la solicitud (línea 54).

**Escenario de falla:** el primer intento consume tiempo y su hold original vence; Automation toma el hold nuevo y emite un comando usando la cota original —o deja la fuente de la cota ambigua—. Payments lo rechaza como expirado, aunque el nuevo hold siga vigente, y el reintento legítimo no puede emitir un QR.

**Cambio propuesto:** en §8, fila A4, especificar que el comando lleva `validUntil = expires_at` del hold nuevo, convertido según I11; en §4, fila del comando vencido, aclarar que la comparación se hace contra esa cota del intento nuevo.

**N-26 — ALTA: `M_barrido` no garantiza que Automation adopte el evento de emisión antes de expirar la solicitud.**

I12 afirma que el barrido no expirará una solicitud con emisión en vuelo, pero define la holgura del broker sin un límite verificable y no incluye una condición que descarte mensajes pendientes de adopción por A4 (línea 54). I6 admite reentregas desde DLQ y eventos fuera de orden (línea 48); B15 contempla alertas y procedimiento de replay de mensajes fallidos, sin una cota de entrega a Automation (§8, línea 192). A4 adopta `issued` según `attemptNumber`, mientras el barrido de Automation expira solicitudes `AWAITING_PAYMENT` con `active_intent_id IS NULL` (línea 206).

**Escenario de falla:** B6 renueva el hold y Pey crea el QR; Payments persiste `ISSUED` y publica `issued`, pero Automation no lo consume antes de `validUntil + M_barrido` —por ejemplo, el mensaje queda en DLQ—. Como aún no adoptó el `intentId`, el barrido puede marcar la solicitud `EXPIRED` antes de que A4 vincule el evento por `attemptNumber`. Esto contradice el caso IT-12(v) y puede dejar una solicitud expirada con un QR emitido y todavía cobrable.

**Cambio propuesto:** en I12 y en E10/A4, definir una garantía operativa comprobable que impida expirar la solicitud mientras la adopción de `issued`/`failed` esté pendiente, incluido el flujo de DLQ y replay; o especificar una salvaguarda que preserve la reserva y gestione el QR si la solicitud llega a expirar antes de la adopción. Ajustar IT-12(v) para comprobar ese límite y la protección del hold.

## C. Cierre

N-23 y N-24 están cerrados. Mantengo abiertos N-25 y N-26; por tanto, todavía no puedo dar acuerdo.

## G. Veredicto

VEREDICTO: DESACUERDO (2 abiertos: N-25, N-26)