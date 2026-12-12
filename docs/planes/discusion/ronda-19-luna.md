# Discusión ronda 19 (Luna 6)

## A. Verificación

- **N-29 queda cerrado.** El criterio 3 ahora limita la regla del webhook a citas del chatbot cuya política exige anticipo. Aclara que las rutas sin anticipo siguen el flujo de Automation y que las citas creadas directamente por el personal quedan fuera del criterio (§1.2, línea 33). Esto concuerda con A1: para las rutas sin anticipo obligatorio no cambia el comportamiento (línea 190).
- La aclaración también cubre la elección de opciones sin anticipo: A1 separa esa ruta del CAS hacia `AWAITING_PAYMENT`, que aplica cuando la política exige anticipo (línea 190). En la rama indicada, `AppointmentRequestService.accept` y `chooseOption` agendan directamente con `booking.book` (`clinerya-automation/clinerya-automation-domain/src/main/java/com/jclinical/automation/domain/service/AppointmentRequestService.java:100-116,152-162`); el plan especifica el cambio futuro para las citas que sí requieren anticipo.
- Gate-P exige que se decida el tratamiento contable de los anticipos en reprogramaciones antes de habilitar cobros a pacientes reales (§8, línea 218). Eso no contradice que, mientras tanto, la función de decisión las trate como citas sin anticipo (A1, línea 190). I7 sigue formulada como hipótesis pendiente de dictamen legal (§1, línea 49).
- En §9 no encontré otra afirmación absoluta que extienda el requisito de webhook a citas sin anticipo. La validación de webhook de la línea 231 es un control para pagos; no contradice el flujo normal de agendamiento sin pago.
- Verifiqué también los cambios de A4: el reintento actualiza `hold_id`, si el nuevo horario no está disponible la solicitud permanece en `PAYMENT_FAILED` y se avisa al paciente, y las opciones vencidas se descartan hasta `declineOptions` (línea 204). El título de A4 incluye `suspended`.

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

Ninguno.

## C. Cierre

No tengo objeciones restantes. Doy **ACUERDO**.

## G. Veredicto

VEREDICTO: ACUERDO