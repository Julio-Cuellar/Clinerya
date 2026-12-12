# CLINYA-2 · W3F · Prueba de punta a punta del flujo de pago (script repetible) — informe de ejecución

Rama `CLINYA-2-e2e-pago` (desde `CLINYA-2-impl`, plan v4.19). Agente W3F.
Entregables: `tools/e2e/pey_payment_flow_e2e.py`, `tools/e2e/README.md`, este informe y una corrección con TDD (H1).

## 1. Tareas y commits

| Qué | Commit |
|---|---|
| Script e2e + README | `42a0c6a` (se completó en el commit siguiente: huecos conocidos, evidencia de renovación del hold, README) |
| H1: `DebugEventListener` ya no registra el contenido de los eventos (teléfono del paciente) | `69ea31b` |
| Informe | este archivo (commit posterior) |

## 2. Cómo se recorrió la cadena (y por qué así)

- El paso 2 del brief («publicar `appointment.request.resolved`») se hizo **por el productor real**: se siembra la solicitud
  `PENDING` + hold de Agenda y el médico demo la acepta con `POST /api/v1/clinics/{clinic}/appointment-requests/{id}/accept`.
  Así Automation cotiza el anticipo con la política de la clínica (`QuotedDepositDecisionAdapter` → `DepositQuotePort`),
  renueva el hold, hace el CAS `PENDING→AWAITING_PAYMENT` y escribe el evento en su outbox; el relay lo publica en
  `jclinical.domain.events`. No se publica nada crudo en RabbitMQ (el contrato, exchange, clave y cabeceras son los reales).
- Todo lo demás es el stack real: Payments (listener B6, PRE_QR contra el servicio antifraude HTTP real, `renewHold` contra
  Agenda, `HttpPeyClient` contra el Pey simulado), webhook público firmado, bandeja + despachador B8, `fraud.assessment.requested`
  consumido por el **worker Python real**, `completed` (B9), `payment.codi.confirmed` consumido por A5 y reserva de la cita.

## 3. Resultado de la corrida (stack actual, imagen sin la corrección H1)

`python3 tools/e2e/pey_payment_flow_e2e.py` → **129 PASS, 0 FAIL, 5 HUECOS conocidos** (≈ 2 min 50 s) la primera vez y
(ver §4) repetida. Detalle por escenario en el README; los números salen de la ejecución real (no estimados).

Evidencia relevante observada en el stack (no solo «verde»):

- A: el intent pasa `ASSESSING → ISSUED` (sondeo), `fraud_reviews` guarda PRE_QR/`ALLOW` y luego POST_WEBHOOK/`ALLOW`
  (worker real); `fake_pey.log`: una sola línea `POST /codi/qr amount=150.5 exp=900 meta={'intentId': '<intent>'}` (anticipo de
  15 050 centavos → `150.5` pesos exactos); `agenda.slot_holds` recibe 2 UPDATE (Automation al aceptar, `renewHold` de Payments);
  `payment_transactions` queda con una fila `PRIMARY/WEBHOOK`; la cita `SCHEDULED` coincide con el horario del hold, que pasa a `CONSUMED`.
- A(a)/(b): el replay no deja rastro; el reintento con otro `webhook-id` queda `DUPLICATE` de la fila original; el segundo
  pago deja ledger `DUPLICATE`, un caso de revisión y ni una segunda cita ni un segundo antifraude.
- B: `REVIEW_REQUIRED`, ledger con $140.00, caso `AMOUNT_MISMATCH` `OPEN`, solicitud `AWAITING_PAYMENT`, sin cita, hold `ACTIVE`,
  mensaje «Estamos verificando tu pago…» (Automation consumió `payment.codi.suspended`).
- C: con el Pey simulado detenido el intent queda `UNKNOWN` sin `pey_charge_id`; tras reiniciarlo y esperar un ciclo de jobs (60 s)
  `fake_pey.log` no contiene ninguna emisión para ese `intentId`; el webhook con `metadata.externalMetadata.intentId` enlaza el
  `codiQrId` nuevo, pasa por `RISK_PENDING` y llega a `PAID` y la cita `BOOKED`. Sigue sin haber emisión.
- D: B12 real: `ISSUED→EXPIRED` (≤ 60 s tras bajar `expires_at`) y `EXPIRED→CLOSED` (tras envejecer `updated_at` por SQL), Automation `PAYMENT_FAILED`,
  hold liberado y aviso al paciente; el ledger queda vacío.
- E: 5 variantes de firma/cabeceras rechazadas con 401/400 y 0 filas en la bandeja.
- Transversal: ninguna DLQ creció, las colas `payments.*`/`automation.*` terminan en 0 mensajes, 0 `ERROR` de payments/automation en el log del backend, el texto del QR no aparece en logs.

## 4. Hallazgos (defectos reales; no se maquillaron en el script)

| Id | Gravedad | Hallazgo | Evidencia | Estado |
|---|---|---|---|---|
| **H1** | media (PII) | `DebugEventListener` (Users) escribe en INFO el `toString()` de **todo** evento de `com.jclinical`; `RealtimePush[... ChatActivity[phone=525599990001 ...]]` deja el teléfono de WhatsApp del paciente en los logs, en cada mensaje del chat y en cada aviso de pago. Rompe «sin PII en logs» (§1.1). | `docker logs clinerya-impl-backend-1 \| grep DebugEventListener` → 46 líneas con el teléfono en una corrida | **Corregido** (`69ea31b`, TDD: `DebugEventListenerTest` rojo por el teléfono en el registro → verde; `users-infra` 35/35). **Requiere reconstruir la imagen**; hasta entonces el script lo marca `HUECO H1` y al cerrarse lo marcará `PASS`. |
| **H2** | media (operación) | El aviso in-app a la clínica al abrirse un caso de revisión (`CaseNotificationPort`, «B12 lo implementa») no está implementado: `PaymentCasesConfig` registra `CaseNotificationPort.NONE` (`@ConditionalOnMissingBean`) y nadie aporta otro bean. Un pago duplicado o con monto distinto abre el caso pero **nadie se entera** salvo que consulte la bandeja de casos. | tras A(b) y B: `SELECT * FROM notifications.notifications WHERE source_module='PAYMENTS'` → 0 filas (solo hay la de billing del seed) | Abierto. Diseño/cableado: lo debe cerrar B11/B12 (adaptador contra `NotificationPublisherPort`, ids y tipo del caso sin PII). No se corrigió: exige decidir texto/severidad/`sourceKey`. |
| **H3** | baja | Un intent que pasa a `REVIEW_REQUIRED` por conflicto duro de B14 (`AMOUNT_MISMATCH`, `SLOT_LOST`) queda con `failure_reason = NULL`: el CAS `moveToReview` solo cambia el estado y la causa solo vive en el caso formal y en el evento `suspended`. Otros caminos (`AMOUNT_UNKNOWN`, `FRAUD_BLOCK`, `FRAUD_TIMEOUT`…) sí fijan `failure_reason`. Consultas/reportes por `failure_reason` y `ReviewCaseService.typeForFailureReason` (NULL → `RECONCILIATION`) no ven la causa. | `payment_intents.failure_reason IS NULL` con `status='REVIEW_REQUIRED'` y un caso `AMOUNT_MISMATCH` (escenario B) | Abierto, diseño (`IntentSnapshot.withFailureReason` existe; cambiar `HardConflictService.moveToReview` a un CAS que fije la causa). No se tocó: B14 está fuera de mi alcance y hay pruebas de B8/B14 que fijan el comportamiento. |
| **H4** | **alta** (dinero) | **Cash no registra el anticipo cobrado**: no existe consumidor de `payment.codi.confirmed` para Cash. `RegisterPeyTicketUseCase`/`TransactionalPeyTicketUseCase` existen, pero (a) ninguna cola de Cash está enlazada a `payment.codi.confirmed` (`rabbitmqctl list_queues`: solo `automation.payment.codi.confirmed`; las colas `are.*` no son de ese evento) y (b) falta el adaptador `PeyTicketPatientLookupPort` (el contenedor solo registra el caso de uso si hay uno). Resultado: la cita queda `BOOKED` y el intent `PAID`, pero **no hay ticket PEY ni `payment.registered` ni asiento contable** del anticipo. El informe de A4/A5 asume que Cash lo consume con su propia cola: no es así en la integración. | tras A: `SELECT count(*) FROM cash.cash_tickets WHERE source='PEY'` → 0; `payment.registered` no se emite | Abierto, cableado entre módulos (Cash + adaptador de lectura en Payments + cola en `DomainEventRoutingInventory`). Fuera de mi alcance; lo reporta el script como `HUECO H4` y lo marcará `PASS` cuando exista el ticket. |

Observaciones (no defectos, para el dueño):

1. Los mensajes de WhatsApp quedan `FAILED` en `automation.outbound_messages` (no hay credenciales de Meta): es lo esperado en el stack; el script solo exige la fila con monto y código.
2. El texto del QR y el teléfono quedan en `outbound_messages.body`/`chat_messages` (ya señalado en A4b §6.3).
3. Los textos de vigencia («hasta Sáb 12/12 21:21 (hora de la clínica)») salen de la zona del JVM: el stack corre en UTC, y por eso el «hora de la clínica» es UTC. En producción la zona de Automation/Agenda debe ser la de la clínica (los `slot_holds` son hora civil sin zona).
4. `ISSUING` y `RISK_PENDING` duran milisegundos: el sondeo no siempre los ve (`ASSESSING`, `ISSUED`, `RISK_PENDING`, `PAID` sí aparecieron en distintas corridas); no se aseveran, se prueban por sus efectos.
5. Reiniciar el Pey simulado reinicia su contador (`FAKEQR00000001`) y existe un índice único sobre `pey_charge_id`: no corras el script con `--keep` y luego otra vez sin limpiar.

## 5. Pruebas ejecutadas (comandos y resultado reales)

| Qué | Comando | Resultado |
|---|---|---|
| e2e completo | `python3 tools/e2e/pey_payment_flow_e2e.py` | 129 PASS / 0 FAIL / 5 HUECOS conocidos (H1–H4) |
| Repetibilidad | segunda ejecución consecutiva del mismo comando (el script limpia al empezar y al terminar) | ver §6 |
| H1 RED | `mvn -o test -pl clinerya-users/clinerya-users-infra -am -Dtest=DebugEventListenerTest -Dsurefire.failIfNoSpecifiedTests=false` | 1 fallo: «no registra el telefono» (el registro contenía `ChatActivityLike[phone=…]`) |
| H1 GREEN | idem | 2/2 |
| `users-infra` completo | `mvn -o test -pl clinerya-users/clinerya-users-infra -am` | 35/35, BUILD SUCCESS |

Sin ejecutar: `*ArchTest,DomainEventTopologyTest` de `clinerya-app` (no toqué topología ni dependencias; la única clase de producción cambiada
es `DebugEventListener`, sin dependencias nuevas), JaCoCo (el cambio de producción es una línea con su prueba).

## 6. No ejecutado / límites

- Pey real: no existe; todo el cobro pasa por el simulado. Meta/WhatsApp: no se envía nada.
- El stack corre la imagen anterior a H1: la corrección se ve solo tras reconstruir (`mvn -o -q package -DskipTests -pl clinerya-app -am` + `docker build`; **no reinicié el stack**).
- No se probó concurrencia ni carga (están en los IT de cada agente).
- `close-after` (5 min) y los 3 min de `orphan-after` no se esperaron: el escenario D envejece `updated_at` por SQL como lo haría el reloj.
- Los plazos reales de B12 obligan a esperar dos ciclos de 60 s (≈ 3 min en total).

## 7. Contratos / archivos para otros

- `tools/e2e/` (nuevo). Variables y requisitos en el README. No se modificó ningún archivo fuera de `tools/e2e`, `docs/planes/ejecucion/` y `DebugEventListener` (+ su prueba nueva).
- Para cerrar H2/H4 el script ya lleva las aserciones (hoy `HUECO`): al integrarlas pasan solas a `PASS`; `--strict` convierte los huecos en fallos para CI.

## 8. Dudas para Julio

1. H4: ¿quién cablea el consumo de `payment.codi.confirmed` en Cash (cola + `PeyTicketPatientLookupPort`)? Hoy el anticipo se cobra y la cita se agenda, pero la caja/contabilidad no lo ven.
2. H2: ¿qué severidad/texto debe tener el aviso a la clínica cuando se abre un caso (duplicado, monto distinto, tardío)?
3. ¿Se quiere que este script corra en CI (requiere el stack docker) o solo como verificación manual de la integración?

## 7. Cierre de los hallazgos H1–H4 (orquestador, rama `CLINYA-2-impl`)

Corrida final: `python3 tools/e2e/pey_payment_flow_e2e.py --strict` → **134 PASS, 0 FAIL, 0 huecos** contra el stack reconstruido.

| Id | Corrección | Commit | Prueba que lo demuestra |
|---|---|---|---|
| H1 | `DebugEventListener` solo registra el nombre de la clase del evento | `69ea31b` | `DebugEventListenerTest` + e2e transversal «sin teléfonos en logs» |
| H2 | `InAppCaseNotificationAdapter` publica el aviso (módulo `PAYMENTS`, `sourceKey` `PAYMENT_CASE_<caso>`, sin datos personales ni montos); `PaymentCasesConfig` lo usa si hay publicador | `6c9eb38` + ajuste del módulo | `InAppCaseNotificationAdapterTest` (5), `PaymentCasesConfigTest` + e2e A(b) y B |
| H3 | `compareAndSetStatus(.., failureReason)`: el conflicto duro fija la causa en la misma sentencia | `e4b776b` | 3 pruebas rojas→verdes de `HardConflictServiceTest` + e2e B |
| H4 | Cola `cash.payment.codi.confirmed`, `PaymentConfirmedCashListener`, `ConfirmedPeyPaymentService` (cuenta CoDi de la clínica; sin cuenta falla explícito a la DLQ) y `PeyCashLookupAdapter` en el ensamblado | `d121313` + calificador del bean | `ConfirmedPeyPaymentServiceTest`, `PaymentConfirmedCashListenerTest`, `CashDomainConfigTest`, topología de eventos + e2e A |

Defectos que solo se vieron al arrancar la aplicación real (las pruebas unitarias no los detectaban):

1. Con la emisión encendida y sin servicio antifraude configurado, la aplicación no arranca (falta `FraudAssessmentPort`). Es correcto fallar cerrado, pero el mensaje no dice qué propiedad falta (`clinerya.antifraud.base-url`).
2. Dos beans de `RegisterPeyTicketUseCase` (servicio y envoltorio transaccional) hacían ambigua la inyección del manejador de H4; se pide el transaccional por nombre y una prueba lo fija.
3. Del Pey simulado, no del producto: al reiniciarlo reutilizaba ids de cobro y chocaba con el índice único de `pey_charge_id`; el intent se quedó en `ISSUING` sin registrar ERROR. Un id repetido de Pey real dejaría el mismo síntoma hasta que B12 lo mueva a `UNKNOWN`.
