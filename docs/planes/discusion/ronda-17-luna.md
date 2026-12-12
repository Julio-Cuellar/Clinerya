# Discusión ronda 17 (Luna 6)

## A. Verificación

- **N-27 queda cerrado.** El `failed` sintético ahora lleva `attemptNumber = 1`; el dedupe precede a la comprobación de caducidad y el evento reemitido tiene un `eventId` determinista (§4, línea 96). La excepción a N-21 para `REQUEST_EXPIRED` está acotada a un evento sin intent y sin llamada a Pey (§8, línea 206).

- **C-3 queda cubierto para solicitudes con anticipo obligatorio.** La ruta conserva el `holdId` de la opción elegida, renueva ese hold y envía ese mismo `holdId` y su `validUntil` en `request.resolved(PAYMENT_REQUIRED)` (§8, línea 189). Libera los holds de las opciones no elegidas; el barrido de E10 libera el hold asociado a la solicitud en `AWAITING_PAYMENT` (líneas 154 y 189). La operación debe seguir el orden global —bloqueo del médico, hold y luego solicitud— y el CAS evita que `declineOptions` o el barrido conviertan una solicitud que ya avanzó; I3 también exige CAS para esas transiciones (§2, línea 42; §6.1, líneas 162–166). La especificación presupone que la renovación, liberaciones, transición y outbox mantienen la atomicidad exigida por I3/I5 y E8; no puedo verificar esa implementación futura en la rama de código.

  El código de `origin/integraciones-y-pruebas` confirma el hueco que se corrige: `chooseOption` agenda directamente y libera las otras opciones después (`AppointmentRequestService.java:100-116`); la conversación confirma la cita al volver (`ConversationService.java:368-381`) y `ChooseProposalTool` devuelve `cita_agendada` (`ChooseProposalTool.java:55-66`). Esos comportamientos requieren el tratamiento de «pago pendiente» que prescribe A1.

- **C-4 queda cerrado en la regla general, pero falta un dato de contrato para `suspended` (N-28).** La bandera pasa a TRUE cuando se aplica un evento al intento activo, incluyendo vínculo o coincidencia con el `intentId` fijado por el reintento; el comando perdido deja la bandera en FALSE, por lo que E10 aún puede barrerlo (§5, línea 134; §8, línea 206). `retry.rejected` tiene CAS correlacionado por intento y el intento propuesto no se crea, así que no deja un intent real atascado (§8, línea 206). Un `suspended` aplicado deja la solicitud esperando y el intent vivo bloqueando reintentos, con seguimiento en B11/B12; es un estado suspendido explícito del diseño, no una transición accidental (§8, línea 206). Sin embargo, ese evento no especifica `attemptNumber`, aunque la regla común lo necesita para adoptar el primer intento.

- **Reprogramaciones:** la exclusión del anticipo está expresamente registrada como fuera del MVP, pendiente de decisión del Líder (§1, línea 15; §14.17, línea 542). La considero una decisión de alcance visible, no una contradicción interna del flujo incluido. Hasta que se decida, conserva el comportamiento actual de reprogramación.

- **Consistencia del resto:** el diff incorpora los cambios indicados; el texto antiguo del barrido basado en `active_intent_id IS NULL` está marcado como sustituido (§14.13, línea 480), y las decisiones anteriores de caducidad y barrido están igualmente señaladas como sustituidas (§14.14–§14.16, líneas 498 y 507, 513–529). E10 concuerda con el predicado único de I12 y con liberar el `holdId` en `AWAITING_PAYMENT` (§2, línea 54; §6, línea 154). No encontré otra contradicción CRÍTICA/ALTA en §3–§8 o §14.x.

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

**N-28 — ALTA: `payment.codi.suspended` no especifica `attemptNumber`, aunque A4 lo necesita para adoptar el primer intento.**

A4 dice que todos los eventos de pago llevan `intentId` y `attemptNumber`, pero enumera solo `issued`, `confirmed` y `failed`; más adelante define `payment.codi.suspended(requestId, intentId, motivo)` sin número de intento (§8, línea 206). A la vez, C-4 exige que un evento `suspended` aplicado vincule/adopte el intento y ponga `payment_event_adopted = TRUE` (§5, línea 134; §8, línea 206).

**Escenario de falla:** llega `suspended` para el intento inicial cuando `activeAttempt = 0` y `activeIntentId = NULL`. Sin `attemptNumber`, A4 no puede aplicar la regla de adopción por número ni establecer de forma definida el vínculo del intento 1. Si no marca el evento como aplicado, el barrido puede liberar el hold pese a que Payments conserva un intento vivo; si lo marca sin una guarda definida, queda indeterminado qué intento adoptó.

**Cambio propuesto:** en A4, especificar `payment.codi.suspended(requestId, intentId, attemptNumber, motivo)` y añadir `suspended` al conjunto de eventos que llevan ambos campos y a la regla de adopción por intento; agregar un caso IT que compruebe la adopción del `suspended` del intento 1 y que el barrido no libere su hold.

## C. Cierre

N-27, C-3 y C-4 quedan atendidos en lo esencial. Mantengo una objeción CRÍTICA/ALTA abierta: N-28, por el contrato incompleto de `suspended`.

## G. Veredicto

VEREDICTO: DESACUERDO (1 abiertos: N-28)