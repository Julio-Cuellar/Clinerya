# Discusión ronda 18 (Luna 6)

## A. Verificación

- **N-28:** v4.18 añade `attemptNumber` a `failed` y `suspended`, y hace que `suspended` participe en la regla de adopción y en la actualización de `payment_event_adopted` (plan §8, A4). IT-12 (xiii) cubre la adopción del primer `suspended`.
- **C-5:** A1 especifica que `chooseOption` actualiza `hold_id`, `start` y `end`, y renueva primero el hold elegido. Si vence, la opción se descarta y quedan las demás; el paciente recibe un mensaje para elegir otra, o vuelve al menú si no quedan opciones. El reintento usa el horario vigente de la solicitud (plan §8, A1 y A4 IT-12 (xi)).
- **Contrato de pago:** la regla detallada de A4 exige `intentId` y `attemptNumber` en `issued`, `suspended`, `confirmed` y `failed`; `retry.rejected` también los lleva. `request.resolved` inicia el intento 1 y define `start`/`end` para el horario activo. No encontré en esas reglas un campo de pago requerido que contradiga esos contratos. La fila de A4 en §8 sí omite `suspended` en su título, aunque el texto detallado lo incluye; conviene alinear el título, pero no invalida la instrucción explícita del cuerpo.
- **Alcance restante:** §14.18 registra N-28 y C-5 como aceptados. La excepción de reprogramaciones está explícita en §1 y condicionada para Gate-P. Sin embargo, queda una contradicción adicional sobre las rutas sin anticipo, descrita abajo.

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

### N-29 — ALTA — Criterio de confirmación contradice rutas que agendan sin anticipo

**Qué está mal:** §1.2, criterio 3, dice sin excepción que solo un webhook válido con estado elegible confirma la cita. A1 mantiene el comportamiento de agendamiento directo cuando no se exige anticipo. No es solo la excepción de reprogramaciones.

**Escenario de falla:** en una clínica cuya política no requiere anticipo, el médico acepta una solicitud y la cita se agenda sin webhook; también puede agendarse cuando el paciente elige una opción propuesta. Eso incumple literalmente el criterio 3, aunque siga la decisión de alcance de A1.

**Evidencia:** plan §1.2, línea 33; plan §8, A1, línea 190 («sin anticipo obligatorio el comportamiento no cambia»). En `origin/integraciones-y-pruebas`, `AppointmentRequestService.java:152-162` agenda al aceptar la solicitud, y `AppointmentRequestService.java:100-116` agenda al elegir una opción. La ruta conversacional termina en confirmación directa: `ConversationService.java:368-380`.

**Cambio propuesto:** precisar el criterio 3 en §1.2 para las citas cuya política exige anticipo, y definir explícitamente que las rutas sin anticipo confirman mediante el flujo normal de aceptación/agendamiento. Así §1.2 y §8 expresan el mismo alcance.

## C. Cierre

No puedo dar ACUERDO mientras N-29 siga abierto. Los cierres de N-28 y C-5 sí quedan verificados; al corregir el criterio de §1.2, el objetivo de converger queda al alcance.

## G. Veredicto

VEREDICTO: DESACUERDO (1 abiertos: N-29)