# Discusión ronda 7 (Luna 6)

## A. Estado

| id | estado | razón / texto exacto si no cierra |
|---|---|---|
| R-07 | RESUELTO | A1 define un puerto de lectura propiedad de Automation, invocado con `requestId`, que devuelve `patientId` y teléfono; mantiene `patientId` fuera del evento, logs y errores. `docs/planes/plan-clinya-2-v4.md:185, 413`. |
| N-17 | RESUELTO | En el plan, E8 convierte fallos de negocio tras `PAID` en resultado y confirma inbox, CAS a `PAYMENT_BOOKING_FAILED` y outbox antes del ACK; los errores técnicos revierten. Esto cubre la excepción de cita pasada que aún lanza el código: `origin/integraciones-y-pruebas:clinerya-agenda/clinerya-agenda-domain/src/main/java/com/jclinical/agenda/domain/service/AppointmentService.java:499`, `origin/integraciones-y-pruebas:clinerya-automation/clinerya-automation-infra/src/main/java/com/jclinical/automation/infra/adapters/out/crossmodule/SlotBookingAdapter.java:48`. Resolución de diseño: `docs/planes/plan-clinya-2-v4.md:148, 202`. |
| N-18 | PARCIAL | La igualdad `activeIntentId = event.intentId` protege contra eventos viejos cuando el intento vigente ya está asociado. Falta especificar cómo se asocia el primero y cómo se reemplaza o limpia el vínculo en un reintento legítimo tras `ISSUE_FAILED` o `CLOSED`. **Texto exacto para cerrar:** «A1 define y persiste `activeIntentId`. Al iniciar cada intento autorizado —incluidos el primero y los reintentos— se asocia el nuevo `intentId` mediante CAS condicionado al estado/intento esperado. `confirmed` y `failed` solo mutan si `activeIntentId = event.intentId`; los eventos de intentos anteriores son no-op. El cierre o fallo terminal retira el vínculo con CAS. IT prueba un reintento tras `ISSUE_FAILED`/`CLOSED` y el `failed` tardío del intento anterior». Citas: `docs/planes/plan-clinya-2-v4.md:90, 94, 185, 201`. |
| N-19 | RESUELTO | E8 exige que la reserva fallida no impida confirmar el inbox ni escribir el outbox, y prueba cita pasada, caso y redelivery. El código actual deja escapar `IllegalArgumentException` por cita pasada y el adaptador solo traduce `SlotUnavailableException`; el plan ya contempla ambas mediante resultado de negocio, savepoint o validación previa. `docs/planes/plan-clinya-2-v4.md:148, 171, 202`; `origin/integraciones-y-pruebas:clinerya-agenda/clinerya-agenda-domain/src/main/java/com/jclinical/agenda/domain/service/AppointmentService.java:499`, `origin/integraciones-y-pruebas:clinerya-automation/clinerya-automation-infra/src/main/java/com/jclinical/automation/infra/adapters/out/crossmodule/SlotBookingAdapter.java:51`. |

## B. Contradicciones nuevas

- `PAYMENT_BOOKING_FAILED` es coherente con A4 y E10: identifica un fallo de reserva después de pago confirmado; A4 conserva `PAYMENT_FAILED` para el fallo de pago, y E10 barre solicitudes pendientes o `AWAITING_PAYMENT` vencidas. El estado de reserva fallida no debería entrar en ese barrido.
- Savepoint y §6.1 son compatibles si A5 toma los bloqueos en el orden global (médico, hold, solicitud) y limita el savepoint al intento de reserva; después confirma el CAS de solicitud y el outbox. E8 exige el bloqueo del médico para validar.
- La guarda de intent sí queda incompleta para reintentos legítimos: §4 permite crear un intent nuevo desde `ISSUE_FAILED` o `CLOSED`, pero A1 no describe el campo ni el enlace del nuevo intent; A4 aplica la guarda también a los eventos de `issued`. Véase N-18 en A y C.

## C. Hallazgos nuevos (solo CRÍTICA/ALTA)

- **N-18 — ALTA, permanece abierto.** Tras un reintento autorizado desde `ISSUE_FAILED` o `CLOSED`, no está definido cómo `activeIntentId` pasa al nuevo intento. Como `request.resolved` no lleva `intentId` y A4 exige la igualdad en mutaciones por eventos de pago, el `issued` inicial o el del reintento no tiene una ruta definida para establecer el vínculo; conservar el anterior también deja abierta una mutación por un `failed` retrasado. Citas: `docs/planes/plan-clinya-2-v4.md:90, 94, 185, 201`.

## D. Riesgo residual y validaciones pendientes

- **Riesgo residual aceptado por Luna:** `domain.unconsumed` es temporal, con TTL y límite; un mensaje no alertado y reproducido a tiempo puede perderse. La mitigación aceptada es alerta y replay oportuno, sin retención permanente.
- **Legal:** emitir dictamen sobre las partes y obligaciones aplicables, privacidad, encargados, transferencias, retención y sujetos obligados; resolver Q-L1, Q-L2, Q-L5 y Q-L8.
- **Contabilidad:** validar CFDI y momento de emisión del anticipo, y el tratamiento de duplicados, tardíos, devoluciones, cuenta transitoria y reclasificación al prestar el servicio.
- **Pey:** confirmar límites y vigencia del QR, campos firmados, idempotencia y su ventana, consulta `getCharge`, función contractual y alcance del secreto de firma por cuenta o global.
- **Seguridad:** confirmar por inventario que el flujo no procesa tarjetas; validar clasificación y controles de datos, manejo de `raw_body`, acceso y retención, y ausencia de PII y secretos en logs, incluido DEBUG.

## G. Veredicto

VEREDICTO: DESACUERDO (1 abierto: N-18)