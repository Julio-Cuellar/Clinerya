# CLINYA-77 — cierre de topología de Payments (B11) · rama `CLINYA-77-b11-topology`

## 1. Tareas y commits
| Parte | Commit | Contenido |
|---|---|---|
| 1/2 (entregables 1 y 3) | `5d4e9ed` | `PaymentsRabbitConfig` (colas `payments.booking.failed` y `payments.retry.requested`), dependencia `clinerya-messaging` en payments-infra, `DomainEventTopologyTest` registra la config |
| 2/2 (entregable 2) | el commit que incluye este documento | `BookingFailedListener` (B11) + su prueba + este informe |

## 2. Pruebas
Entorno: `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`, `MAVEN_OPTS=-Xmx768m`, `mvn -o`.

- ROJO inicial (base de la rama): `mvn -o test -pl clinerya-app -am -Dtest=DomainEventTopologyTest -Dsurefire.failIfNoSpecifiedTests=false` → `Tests run: 3, Failures: 2` — «Routing keys sin cola enlazada: [appointment.booking.failed, payment.retry.requested]».
- ROJO de `PaymentsRabbitConfigTest`: error de compilación (falta `PaymentsRabbitConfig` y el paquete `com.jclinical.messaging`, ausente del pom de payments-infra). ROJO de `BookingFailedListenerTest`: `cannot find symbol class BookingFailedListener`.
- VERDE: `PaymentsRabbitConfigTest` 5/5; `BookingFailedListenerTest` 14/14.
- Suite de Payments: `mvn -o test -pl clinerya-payments/clinerya-payments-domain,clinerya-payments/clinerya-payments-infra -am` → domain 76, infra 94 (incluye 19 nuevas), 0 fallos, BUILD SUCCESS.
- App: `mvn -o test -pl clinerya-app -am -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` → 15 pruebas (AutomationIsolation 4, PermissionEnforcement 2, PaymentsIsolation 6, DomainEventTopology 3), 0 fallos. Las aserciones de `DomainEventTopologyTest` no se tocaron: solo se añadió `PaymentsRabbitConfig` al contexto.
- Cobertura: sin jacoco; estimación por inspección: todas las ramas del código nuevo (normalización `SLOT_TAKEN`, paso directo, `holdId` nulo, motivo vacío, propagación de errores, logs, anotaciones, 4 beans de topología) tienen prueba.

## 3. No ejecutado / no verificado
- Declaración real de las colas contra RabbitMQ y consumo/entrega real del listener (no hay Docker ni broker): la topología se verifica sin broker con `TopologyVerifier`; la deserialización la hace el `Jackson2JsonMessageConverter` de `domainEventListenerContainerFactory` (mismo patrón que los listeners de Automation), sin prueba con broker.
- Idempotencia contra PostgreSQL real (los `*IT` no corren aquí): se apoya en los índices únicos ya existentes y en `JdbcReviewCases.openIfAbsent` (`ON CONFLICT DO NOTHING`); el replay a nivel de servicio ya lo prueba `ReviewCaseServiceTest.aReplayOfBookingFailedChangesNothingAndNotifiesOnce`, y a nivel de listener se prueba que una reentrega llega con un `BookingFailure` igual.
- Arranque completo del contexto Spring de la app (requiere DB).

## 4. Contratos para otros agentes
- Colas: `PaymentsRabbitConfig.BOOKING_FAILED_QUEUE = "payments.booking.failed"` (clave `appointment.booking.failed`) y `RETRY_REQUESTED_QUEUE = "payments.retry.requested"` (clave `payment.retry.requested`). Ambas con `EventQueues.consumerQueue` (DLX `jclinical.dlx`, DLK = la clave); sus DLQ (`domain.events.dlq` y `payments.dlq`) las declara `clinerya-messaging`, aquí no hay otra.
- `payments.retry.requested` está **reservada para B6b y sin listener**; hasta que exista el consumidor los mensajes se conservan en la cola (el productor, A6, aún no expone el reintento). B6b debe poner `@RabbitListener(queues = PaymentsRabbitConfig.RETRY_REQUESTED_QUEUE, containerFactory = "domainEventListenerContainerFactory")` y NO redeclarar la cola.
- `BookingFailedListener.onBookingFailed(AppointmentBookingFailedEvent)`: normaliza `SLOT_TAKEN` → `SLOT_LOST` (único motivo que mueve `PAID → REVIEW_REQUIRED`); el resto de motivos pasa tal cual y abre `BOOKING_FAILED`. Sin inbox: la unicidad `(transaction_id, case_type)` / `(intent_id, case_type)` basta.
- payments-infra ahora depende de `clinerya-messaging` (sin versión: la gestiona el parent).

## 5. Fuera de alcance tocado
Solo `clinerya-app/src/test/.../DomainEventTopologyTest.java` (autorizado en el entregable 3). Ningún otro archivo ajeno.

## 6. Discrepancias y dudas para el orquestador
1. **`SLOT_TAKEN` vs `SLOT_LOST`**: Automation publica `SLOT_TAKEN` (rechazo de Agenda) pero `BookingFailure.isSlotLost()` solo reconoce `SLOT_LOST`; sin normalizar, el caso de horario perdido nunca se abriría como `SLOT_LOST` ni movería el intent a revisión (el plan E8 dice «SLOT_LOST solo si otro ocupó el horario»). Se resolvió en el listener (interpretación conservadora, no se tocó el dominio). Alternativa: normalizar dentro de `BookingFailure`.
2. **`FraudAssessmentTopology` (B5, payments-infra)** declara colas `payments.fraud.assessment.*` con `x-dead-letter-routing-key = payments.fraud.assessment.*.dead` y DLQ propias, lo que contradice la convención de B15 (DLK = la clave, DLQ compartidas `domain.events.dlq`). No está en `DomainEventTopologyTest` (por eso hoy no falla), pero si se registrara, `TopologyVerifier` la marcaría. No se tocó (fuera de alcance); conviene alinearla en una tarea aparte.
3. Un `reason` vacío/nulo en el evento termina en la DLQ tras los 3 reintentos (error no reintentable que igualmente se reintenta); es coherente con «nunca se descarta en silencio».
