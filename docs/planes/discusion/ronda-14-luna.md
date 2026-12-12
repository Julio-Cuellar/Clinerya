# Discusión ronda 14 (Luna 6)

## A. Incorporación de N-22

**N-22 está incorporado, pero no queda cerrado de forma suficiente.** La fila A4 define `validUntil`, el rechazo en B6/B6b y el replay posterior al barrido, pero deja huecos en el límite entre validar el evento y emitir el cobro.

1. **Carrera entre vigencia y cobro.** B6/B6b comprueban `now ≤ validUntil` “antes de crear el intent o emitir cobro” (§8, línea 203), sin definir una segunda comprobación inmediatamente antes de llamar a Pey ni qué debe pasar si la vigencia caduca durante PRE_QR o `renewHold`. Un evento aceptado justo antes de vencer puede continuar el flujo después del vencimiento. La renovación del hold ocurre antes de la llamada a Pey (§3, línea 72); la rama vigente del código rechaza un hold cuya expiración ya pasó (`SlotHold.java:31-32`, `OnlineBookingService.java:123-127`), y el plan propone cambiar ese comportamiento para `bookPaidHold` (§6, línea 149). No puedo verificar en el código actual una implementación de pagos ni de `renewHold`; esas son especificaciones del plan. Hace falta definir el corte temporal de la emisión y garantizar que el hold cubra la vigencia real del QR.

2. **Relación entre `validUntil`, hold, `qr_ttl` y margen.** A1 establece `validUntil = vencimiento del hold + margen` (§8, línea 186), mientras B6 renueva el hold “hasta TTL máx. del QR + margen” (§3, línea 72) y el barrido espera `validUntil + margen` (§8, línea 203). No se precisa si son el mismo margen ni desde qué instante se calcula cada plazo. El resultado podría aceptar la solicitud después del vencimiento del hold, con una ventana efectiva ampliada por dos márgenes. El hold actual expira cuando `expiresAt` ya no es posterior a `now` (`SlotHold.java:31-32`). El plan debe definir una única relación temporal y qué vigencia se garantiza para el QR.

3. **Estado `REQUEST_EXPIRED`.** El §4 permite crear un intent nuevo en `ASSESSING` (§4, línea 94) y enumera transiciones desde ese estado, pero no contiene transición a `ISSUE_FAILED` con razón `REQUEST_EXPIRED` (§4, líneas 94-98). A la vez, A4 dice que, si el evento venció, “se registra el intent en `ISSUE_FAILED`” (§8, línea 203), aunque el rechazo se describe antes de crear el intent. Esto no concuerda con la máquina de estados ni aclara si el evento expirado crea una fila terminal o solo consume el comando. Debe especificarse una ruta de rechazo consistente con §4 y con la deduplicación de comandos.

4. **Cobertura de IT-12.** La fila A4 sí nombra el replay de ambos mensajes después del barrido, pero no concreta el estado previo, la frontera temporal del replay ni las aserciones (ningún intent/cargo nuevo, rechazo persistido y solicitud ya expirada). La matriz enumera `request.resolved` repetido o replay tardío como E5 (§6, línea 146) y la descripción general de IT-12 incluye E5 (§6, línea 157); eso no demuestra por sí solo que se ejecute el escenario específico de N-22. Debe añadirse ese caso con pasos y resultados esperados explícitos.

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

**N-23 — ALTA: la caducidad no protege contra la carrera hasta la emisión ni fija una vigencia coherente para el hold.** La comprobación de `validUntil` no tiene un punto de serialización con la llamada a Pey, y el plazo se define como vencimiento del hold más margen, aunque se vuelve a sumar un margen en el barrido. Si el evento pasa la comprobación antes del límite y el procesamiento se demora, podría llegar a la emisión después de expirar el hold original; el plan no especifica con claridad qué barrera impide ese cobro ni cuál es el plazo que debe cubrir el hold renovado. La emisión puede dejar un QR cobrable mientras la reserva asociada ya no está protegida.

**Evidencia:** [plan-clinya-2-v4.md](/home/julio_jcode/Documentos/Clinerya-1/docs/planes/plan-clinya-2-v4.md:72) (renovación previa a Pey), [línea 186](/home/julio_jcode/Documentos/Clinerya-1/docs/planes/plan-clinya-2-v4.md:186) (`validUntil`), [línea 203](/home/julio_jcode/Documentos/Clinerya-1/docs/planes/plan-clinya-2-v4.md:203) (comprobación y margen del barrido); código de Agenda en `SlotHold.java:31-32` y `OnlineBookingService.java:123-127` (hold expirado no es activo).

**Cambio propuesto:** §8, fila A1, precisar cómo se calcula `validUntil`; §8, fila B6 y §3, fila del flujo de emisión, definir la comprobación previa a Pey y asegurar que el hold cubra la vigencia real del QR más un único margen documentado. Alinear con ello el margen del barrido.

**N-24 — ALTA: la ruta `REQUEST_EXPIRED` no está definida en la máquina de estados.** El plan exige registrar un intent en `ISSUE_FAILED`, pero §4 no permite la transición desde un evento vencido y tampoco aclara si se crea un intent cuando el rechazo ocurre antes de crearlo. Esto puede producir una implementación que omita el rechazo, viole la máquina o cree una fila que contradiga la política de idempotencia.

**Evidencia:** [plan-clinya-2-v4.md:94-98](/home/julio_jcode/Documentos/Clinerya-1/docs/planes/plan-clinya-2-v4.md:94) (creación y transiciones iniciales), [línea 203](/home/julio_jcode/Documentos/Clinerya-1/docs/planes/plan-clinya-2-v4.md:203) (`REQUEST_EXPIRED`).

**Cambio propuesto:** §4, añadir la ruta explícita para evento vencido —incluido si crea o no un intent terminal— y alinearla con §8, fila B6/B6b, y con `payments.consumed_commands`.

No registro como hallazgo separado la falta de detalle de IT-12: la fila A4 sí lo prescribe, pero la prueba necesita pasos y aserciones concretos para verificar esa garantía.

## C. Contraste de puntos de la revisión independiente

1. **B3-spike como go/no-go — Acepto con matiz.** Es correcto exigir un resultado explícito antes de iniciar B6/B8 con dependencias de Pey. El plan ya hace B8 depender del spike y marca `getCharge`, idempotencia, vigencia y secreto por cuenta como asuntos por confirmar (§8, líneas 188-189; §4, línea 106). Si Pey no permite consulta concluyente, el plan ya contempla `REVIEW_REQUIRED` y no reintentar (§4, líneas 106 y 110). Recomiendo convertir la salida del spike en go/no-go documentado para B6/B8 y para cualquier decisión de contrato que dependa de Pey. No bloquearía por ello M-unknown ni el trabajo preparatorio de A1: no requieren afirmar esas capacidades. La alternativa de revisión manual puede preservar la garantía, pero implica que el caso puede quedar bloqueado hasta resolución operativa.

2. **Calendario — Acepto.** El propio plan reconoce que la ventana de Fase 0 del Líder “no es creíble sin esa estimación” y recoge la estimación alternativa del tercer revisor (§8, línea 217). Debe tratarse como provisional y rehacerse con persona-días y disponibilidad antes de comprometer las fechas.

3. **Filas extensas y decisiones antiguas — Mayormente deuda de legibilidad, con la inconsistencia de `REQUEST_EXPIRED` cubierta por N-24.** La fila A4 de §8 y E8 de §6 son difíciles de revisar y convendría dividirlas o resumirlas con referencias a un protocolo dedicado. En cambio, las decisiones antiguas no parecen cambiar la especificación vigente: §14.1 conserva el antiguo `ISSUE_FAILED` para D4 (§14.1, línea 342), pero el flujo actual ya dice `CANCELLED` si Pey creó un cargo (§3, línea 75; §4, líneas 97-98). §14.8 menciona `currentAttempt`, pero §14.9 declara expresamente que se sustituye ese puerto (§14.9, línea 442). Son registros históricos con sucesión discernible, no contradicciones actuales de la máquina; sí conviene marcarlos como sustituidos.

4. **Complejidad del MVP — No eliminaría mecanismos sin preservar sus garantías.** Los dos inboxes corresponden a consumidores de módulos distintos; el plan los asigna a Payments y Automation (§5, líneas 129-130), en línea con la propiedad modular. `attemptNumber` permite distinguir eventos fuera de orden y hacer no-op con intentos anteriores (§8, línea 203); no veo sustituto más simple que preserve esa propiedad. Los eventos `issued`, `failed`, `suspended`, `retry.rejected` y `booking.failed` describen resultados distintos con efectos distintos: liberar el hold, conservarlo, devolver un reintento rechazado o abrir un caso de reserva fallida. No propongo quitar ninguno sin rediseñar y volver a probar esas garantías. La simplificación prioritaria es editorial: extraer el protocolo A4 y hacer más legibles sus estados y casos.

## D. Cierre

N-22 aborda el replay tardío, pero su aceptación no cierra la ventana entre validación y emisión, deja ambigua la relación entre caducidades y márgenes, y asigna a `REQUEST_EXPIRED` un estado no definido por §4. El replay posterior al barrido está nombrado, aunque IT-12 aún no especifica sus aserciones verificables. Mantengo abiertos N-23 y N-24.

## G. Veredicto

VEREDICTO: DESACUERDO (2 abiertos: N-23, N-24)