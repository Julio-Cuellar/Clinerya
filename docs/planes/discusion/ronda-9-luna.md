# Discusión ronda 9 (Luna 6)

## A. N-18

**N-18 permanece abierto (ALTA).** `currentAttempt(requestId)` corrige el caso en que Payments ya creó el intento 2 antes de la consulta, pero no evita una carrera entre la consulta y los efectos de A4: A4 lee que el intento 1 está terminal y no hay reintento; luego se crea el intento 2 y B6 alcanza a renovar el hold y emitir el cobro antes de que A4 cambie la solicitud a `PAYMENT_FAILED` y libere el hold. La lectura de solo consulta no hace atómica esa decisión con el CAS y la liberación. (`docs/planes/plan-clinya-2-v4.md:201`)

A5 conserva una salida financiera: acepta `confirmed(2)` desde `PAYMENT_FAILED` y registra el fallo de reserva con `booking.failed` y un caso. Pero E8 prohíbe revivir un hold `RELEASED`; por tanto, ese respaldo no recupera la cita si el cobro ya se emitió antes de la liberación. Evita dejar el dinero sin caso, pero no evita el fallo de reserva ni la notificación contradictoria. (`docs/planes/plan-clinya-2-v4.md:148`, `docs/planes/plan-clinya-2-v4.md:202`) La prueba planeada para `failed(1)` tardío no especifica este intercalado entre consulta, creación del intento 2 y liberación. (`docs/planes/plan-clinya-2-v4.md:201`)

Sobre dependencias: consultar Payments por `requestId`, sin FK ni escritura cruzada, respeta 1.6. No crea ciclo si el puerto público está en Payments domain y el adaptador consumidor en Automation infra: ArchUnit permite APIs públicas, prohíbe que Automation alcance Payments infra y prohíbe que Payments domain dependa de Automation. (`docs/planes/plan-clinya-2-v4.md:25`, `clinerya-app/src/test/java/com/jclinical/app/architecture/AutomationIsolationArchTest.java:41`, `clinerya-app/src/test/java/com/jclinical/app/architecture/PaymentsIsolationArchTest.java:31`, `clinerya-app/src/test/java/com/jclinical/app/architecture/PaymentsIsolationArchTest.java:55`) Automation infra aún no declara esa dependencia; para cumplir 1.5, hay que documentar la alternativa y la autorización específica del nuevo contrato. A4 aparece en el paquete de autorización, pero la nota identifica expresamente el puerto hacia Agenda, no `currentAttempt`. (`clinerya-automation/clinerya-automation-infra/pom.xml:19`, `clinerya-payments/clinerya-payments-domain/pom.xml:20`, `docs/planes/plan-clinya-2-v4.md:24`, `docs/planes/plan-clinya-2-v4.md:218`)

A5 no reabre una solicitud que ya esté en otro estado **si** su CAS acepta únicamente `AWAITING_PAYMENT` o `PAYMENT_FAILED`: `REJECTED`, `DECLINED`, `EXPIRED` y `BOOKED` quedan fuera. El modelo actual no define un estado ni una operación para cancelar una solicitud en espera de pago; el flujo existente de cancelación del paciente cancela una cita con `appointmentId`. Si se añade cancelación de solicitudes durante el pago, deberá tener un estado terminal excluido de A5. (`docs/planes/plan-clinya-2-v4.md:201`, `clinerya-automation/clinerya-automation-domain/src/main/java/com/jclinical/automation/domain/model/AppointmentRequest.java:57`, `clinerya-automation/clinerya-automation-domain/src/main/java/com/jclinical/automation/domain/agent/tools/ConfirmActionTool.java:101`)

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

Ninguno adicional; N-18 sigue abierto.

## C. Cierre

El plan v4.8 sigue en discusión. Para cerrar N-18, A4 necesita una garantía que impida que comience un reintento entre la consulta y la liberación del hold, o un protocolo equivalente que cierre esa ventana.

## G. Veredicto

VEREDICTO: DESACUERDO (1 abierto: N-18)