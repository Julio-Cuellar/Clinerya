# Discusión ronda 10 (Luna 6)

## A. N-18

**La carrera original queda RESUELTA.** A4 serializa el reintento con el CAS de Automation, y Payments solo puede crear el intento siguiente por el comando de Automation. No hay una ruta autónoma por B12, por replay de `request.resolved` ni por la conciliación de `UNKNOWN`: B12 opera sobre el intento existente; el replay recupera ese intento; la conciliación no reintenta automáticamente (`docs/planes/plan-clinya-2-v4.md:94`, `:100–105`, `:199`, `:201`). La dependencia Automation→Payments también desaparece (`:440–441`).

Una reentrega del mismo comando queda protegida por su llave de idempotencia, el inbox de I6 y las restricciones únicas por solicitud/intento y `source_event_id` (`:48`, `:94`, `:128`). El índice de intent vivo impide crear otro mientras el anterior esté en `CANCELLED`, `EXPIRED` o `REVIEW_REQUIRED` (`:128`). Si el intento anterior sigue cobrable, ese índice bloquea el nuevo intent; el plan no especifica qué respuesta recibe Automation al chocar con ese índice (N-21).

El hold nuevo no contradice §6.1 si la transacción respeta el orden global: bloqueo del médico, hold y luego solicitud. El texto debe implementarse con ese orden, aunque enumere el CAS antes de `holdSlot` (`:159–162`, `:201`).

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

- **N-20 — ALTA: el primer evento del intento reintentado no puede asociarse.** Al procesar `failed(n)`, A4 retira `activeIntentId`; después, la transacción de reintento fija `activeAttempt=n+1`, pero el comando solo lleva `requestId`, `holdId` y `attemptNumber`. Cuando llega `issued(n+1, intentId)`, su número ya es igual a `activeAttempt`: la regla solo adopta intentos con número mayor y para el caso igual exige que coincida el `intentId` vigente. Como este sigue vacío, A4 hace no-op. Luego `confirmed(n+1)` tampoco pasa la guarda de `activeIntentId`; la solicitud queda en `AWAITING_PAYMENT` aunque se haya pagado (`docs/planes/plan-clinya-2-v4.md:201`). Hace falta permitir que el primer evento del intento pendiente vincule atómicamente su `intentId`, o definir otro mecanismo de vinculación.

- **N-21 — ALTA: el conflicto con un intent vivo deja el reintento sin resultado para Automation.** Si `payment.codi.failed` lleva a `PAYMENT_FAILED` mientras el intent anterior sigue vivo, A6 puede fijar `activeAttempt=n+1`, tomar el hold nuevo y emitir el comando. El índice bloquea correctamente un segundo intent, pero el plan no define un rechazo o evento de resultado para Automation. La solicitud queda en `AWAITING_PAYMENT` sin intent nuevo; si el QR anterior cobra, ese pago es del intento anterior y no confirma automáticamente la cita (`:94`, `:116–118`, `:128`, `:201`). Debe restringirse `failed` a estados que permitan reintento seguro y definirse la respuesta cuando el índice impida crear el intent.

## C. Cierre

El protocolo resuelve N-18 y elimina el puerto de consulta. El cierre sigue abierto por dos fallos ALTA en el flujo de reintento: no se vincula el intent nuevo y no hay resultado definido cuando el índice de intent vivo bloquea su creación.

## G. Veredicto

VEREDICTO: DESACUERDO (2 abiertos: N-20, N-21)