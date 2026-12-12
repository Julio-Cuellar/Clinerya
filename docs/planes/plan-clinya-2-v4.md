# Plan v4.19 · Épica CLINYA-2 — Pagos Pey/CoDi, chatbot, citas y ventas

- **Estado:** ACORDADO entre Claude y Luna 6 tras 12 rondas (`VEREDICTO: ACUERDO`, ronda 12; informes en `docs/planes/discusion/`). Revisión independiente del tercer agente Claude: v4.3 (R-01…R-15, incorporados y validados por Luna) y pasada final sobre v4.12 (§14.12). Pasada final del tercer agente sobre v4.12 incorporada (F-01…F-11, §14.13); ronda 13 de Luna incorporada (§14.14: N-22); ronda 14 de Luna incorporada (§14.15: N-23, N-24). ronda 15 (Luna y segundo agente Claude) incorporada en v4.16 (§14.16: N-25, N-26, C-1, C-2). ronda 16 incorporada en v4.17 (§14.17: N-27, C-3, C-4). ronda 17 incorporada en v4.18 (§14.18: N-28, C-5). ronda 18 incorporada en v4.19 (§14.19: N-29 y observaciones). **ronda 19: ACUERDO de Luna 6, del segundo agente Claude y del Claude principal sobre v4.19 (§14.20); sigue siendo un plan, no una autorización.** **Es un plan, no una autorización:** ninguna fase se implementa sin la autorización 1.3 de Julio Cuellar (§8). Sin código, Jira ni Confluence tocados.
- **Fecha base:** 2026-12-11. **Rama de integración:** `integraciones-y-pruebas`.
- **Sustituye en alcance y orden al plan v3** (Confluence "Plan integrado CLINYA-2 + CLINYA-3 (v3)"). Conserva sus decisiones D1–D8 salvo lo indicado en §7.
- **Roles** (sin nombres propios): *Dev-Payments* (núcleo de Payments, A3, A5, B14, B12), *Dev-Antifraude/Cash* (servicio Python K0–K8, B10, A8), *Líder* (intents, webhook, outbox, confirmación, Automation, casos, despliegue y autorizaciones 1.3).
- **Qué se pide a los revisores:** discrepancias, huecos de seguridad, huecos en los algoritmos (máquina de estados, concurrencia, idempotencia, conciliación) e incumplimientos normativos. Toda afirmación sobre el código se verifica contra `origin/integraciones-y-pruebas` (solo lectura).

---

## 1. Alcance y reglas

Completar las 19 subtareas pendientes de CLINYA-8 y CLINYA-9 (B2, B3, A1, A3, B6, A8, B8, B9, IT11, B14, B10, B11, B12, A4, A5, IT10, A6, A7; CLINYA-85 ya está en código y solo falta cerrarlo en Jira) más las tareas nuevas de este plan (B15, B16). Ya hecho: G0, B1, B4 (M2), B7 (webhook con bandeja M3), B13, A2.

Fuera del MVP: reclasificación del anticipo a ingreso al prestar el servicio (D7), anticipo en reprogramaciones (`replacesAppointmentId`: decisión pendiente del Líder; hasta entonces mantienen el comportamiento actual, C-3), Prometheus/Alertmanager y usuario RabbitMQ de mínimo privilegio (D6), PDF/correo del comprobante.

### 1.1 Reglas del proyecto (Confluence "Reglas del proyecto y arquitectura modular de Clinerya", versión 3)
| Regla | Contenido | Consecuencia en este plan |
|---|---|---|
| 1.1 | Un commit por fase con clave Jira | un commit por tarea; excepciones documentadas en Jira |
| 1.2 | Todo pasa por la rama de pruebas (PR a `integraciones-y-pruebas`) | sin promoción a otra rama sin autorización |
| 1.3 | Toda fase la autoriza Julio Cuellar (comentario en Jira o referencia inequívoca); tablas, eventos, dependencias o costos nuevos requieren autorización adicional; la aprobación de una fase no autoriza el despliegue | ver §8 |
| 1.4 | Bitácora personal fuera del repositorio, sin secretos ni datos clínicos | cada agente/persona |
| 1.5 | Respetar la arquitectura: lógica en el módulo dueño; cambios de límites, contratos o persistencia compartida se documentan con alternativas y se autorizan | B15 toca el módulo compartido `clinerya-messaging`; el puerto Payments→Agenda y los eventos nuevos son cambios de contrato |
| 1.6 | Cada módulo es dueño de sus tablas; referencias entre módulos por id, sin FK ni escritura cruzada | ledger y casos en Payments; `appointment_id` de hold en Agenda; Cash solo por su interfaz |
| 1.7 | Migraciones `V<AAAAMMDD>_<HHMM>__nombre.sql`, documentadas (objetivo, objetos, reversión), probadas en base vacía y con datos, validadas por `tools/migrations/check_migrations.py`; no se editan las aplicadas | ver §5 |
| 1.8 | JavaDoc en APIs públicas (unidades, zona horaria, idempotencia, efectos) | toda API nueva |
| §2.7 | Consumidores registran inbox/ID de evento y aplican efectos una sola vez; sin transacción distribuida | I6 |

### 1.2 Criterios de aceptación de la épica
1. El LLM nunca aporta monto, crea un QR sin aprobación ni cambia estados.
2. Todo QR o push cuelga de un `PaymentIntent` con UUID.
3. En toda cita de la épica cuya política exige anticipo, solo un webhook válido con estado elegible la confirma (o el override D5 de un pago ya liquidado y registrado, §4; O-Q). Las rutas sin anticipo obligatorio (política sin anticipo y, mientras el Líder no decida lo contrario, reprogramaciones) siguen el flujo normal de aceptación/agendamiento de Automation y no pasan por Pey. El criterio aplica a las citas creadas por el chatbot, no a las que el personal crea directamente en la agenda (N-29).
4. El ticket CODI aparece en ventas del día y alimenta Accounting por `payment.registered`.
5. Un webhook, evento o mensaje repetido no duplica cita, ticket, asiento ni confirmación.
6. `SLOT_LOST` registra el dinero y abre caso de revisión.
7. El cierre de caja excluye los tickets PEY.

## 2. Invariantes de diseño (obligatorios para toda tarea)

| Id | Invariante |
|---|---|
| I1 | Todo monto en centavos enteros (`BIGINT`). La única conversión a pesos (`BigDecimal`, escala 2) ocurre en `PeyClient` (hacia Pey) y en el puerto Payments→Cash (hacia Cash). |
| I2 | El LLM no calcula, propone ni modifica montos, QR ni estados. El monto sale de `quoteDeposit` (política de la clínica). |
| I3 | Toda transición de estado es compare-and-set: `UPDATE ... SET status = :nuevo WHERE id = :id AND status = :esperado`, verificando filas afectadas. Solo quien actualiza 1 fila produce efectos. Esto aplica también a Agenda (holds) y Automation (solicitudes). |
| I4 | Todo efecto de negocio tiene una llave natural única en base, no una lectura previa. |
| I5 | Todo evento sale por outbox escrito en la misma transacción que el cambio de estado. El relay solo marca publicado tras *publisher confirm* sin retorno de mensaje no enrutable (B15). |
| I6 | Entrega al-menos-una-vez y **sin supuesto de orden**: todo consumidor es idempotente (inbox por `eventId` + llave de negocio), decide por estado actual con CAS y tolera eventos fuera de orden, incluido el replay desde DLQ. |
| I7 | **Hipótesis a validar, no afirmación:** Clinerya no custodia ni intermedia fondos; el cobro CoDi se acredita en la cuenta de la clínica. Hasta el dictamen legal (§10) no se asigna ninguna obligación regulatoria a Pey, a la clínica ni a Clinerya, y el cobro a pacientes reales no se habilita. |
| I8 | Fail-closed: sin respuesta válida del antifraude en 800 ms no se emite cobro. |
| I9 | Sin PII ni secretos en logs, eventos ni errores, **a ningún nivel de log (incluido DEBUG)**. Los eventos nuevos de Payments llevan `intentId`/`requestId`/`clinicId`, no `patientId`. `patient_hmac` es dato seudonimizado (no anónimo) con llave versionada. La llave de Pey solo existe en Payments (ArchUnit). |
| I10 | Referencias entre módulos por id, sin claves foráneas (regla 1.6). |
| I11 | Pagos y vigencias de Payments en `Instant`/`TIMESTAMPTZ` (UTC). Los holds de Agenda (`start_at`, `end_at`, `expires_at`) son hora civil de clínica (`timestamp` sin zona; el `Clock` de Agenda es hoy `systemDefaultZone()`, es decir, la zona de la JVM, no una zona por clínica: el despliegue fija la TZ y IT-12a corre con esa TZ); no se migra su tipo en el MVP porque el TTL es de minutos y la columna es de Agenda. Una única función de conversión `Instant ↔ hora civil` usa el mismo `ZoneId` que el `Clock` de Agenda y toda comparación de vigencia entre módulos pasa por ella; **Requisito antes de Gate 1:** la subprueba **IT-12a (DST)**, desdoblada de IT-12 y ejecutada en Fase 0/1 como prerrequisito de Gate 1, prueba la expiración en una zona con retroceso de horario DST (crea un hold a las 01:55 de la primera ocurrencia, TTL 10 min, y verifica que a los 10 minutos reales ya no esté activo) y ejecuta la comparación con zonas de JVM distintas. Si falla cualquiera de las aserciones, se migra `expires_at` a `TIMESTAMPTZ` **antes de Gate 1**, bajo autorización 1.3 adicional. Referencia del riesgo: `OnlineBookingService.java:97-103`, `SlotHold.java:31-33`, `V59` (`timestamp` sin zona). |
| I12 | **Caducidad de la solicitud de pago (N-22/N-23).** Una sola cota temporal: `validUntil` = `expires_at` del hold de la solicitud (instante UTC, convertido con la función de I11), **sin margen**. **Barrera autoritativa:** `renewHold` (CAS desde `ACTIVE`, bajo el bloqueo del médico, E13) rechaza todo hold con `expires_at ≤ now` y nunca lo revive; B6 llama a Pey solo tras un `renewHold` exitoso, y este deja el hold vigente hasta `now + qr_ttl + margen_QR`, de modo que **ningún QR se emite sin una reserva protegida durante toda su vigencia real** (si Pey excede ese hold, rige D-2: `CANCELLED`). La comprobación `now ≤ validUntil` de B6/B6b es **temprana** (evita PRE_QR y la creación del intent) y no sustituye a `renewHold`. **Un único margen operativo:** `M_barrido` = PRE_QR (800 ms) + N de B12 (que ya incluye `renewHold` + timeout total de `PeyClient` + margen, §4: se cuenta una sola vez) + `T_entrega` (cota de entrega de `issued/failed/suspended` a Automation: política de reintentos del listener —hoy 3 intentos con backoff de 5 s y 30 s, `RabbitListenerRetryConfig.java:28-35`— más el ciclo del relay y holgura); `M_barrido` es una propiedad de configuración compartida de `clinerya-app` (no una llamada entre módulos, reglas 1.5/1.6); `T_entrega` inicial = 120 s (≈ 35 s de reintentos del listener + ciclo del relay + holgura). **Predicado único del barrido** de `AWAITING_PAYMENT` (CAS en un `UPDATE … WHERE`): `status = AWAITING_PAYMENT AND payment_event_adopted = FALSE AND now > valid_until + M_barrido` (columnas de M5; `valid_until` es el `validUntil`). Ninguna emisión puede iniciarse después de `validUntil` (la frena `renewHold`) y toda emisión iniciada antes termina (`ISSUED` o terminal) y su evento llega a Automation dentro de `M_barrido`, así que **mientras la entrega respete `T_entrega` el barrido no expira una solicitud con una emisión en vuelo**. **Residual aceptado (N-26):** si `issued/failed/suspended` llega fuera de `T_entrega` (DLQ o `dead`), el barrido puede expirar la solicitud y liberar el hold con un QR aún cobrable; entonces A4 lo trata como no-op de estado, registra la métrica `LATE_ISSUED_ON_TERMINAL_REQUEST` con alerta in-app, y si el paciente paga rige F-01 (`confirmed` → `booking.failed(REQUEST_NOT_BOOKABLE)` + caso con disposición contable: el dinero nunca queda sin caso). La detección es la alerta de profundidad de `payment.*` en la DLQ (B15) más una alerta por antigüedad de las filas `payment.*` pendientes o `dead` del outbox (Automation no ve el `issued` que aún no adoptó). `margen_QR` (margen del hold sobre la vigencia del QR, §3/D-2) es un concepto distinto de `M_barrido`. |

## 3. Flujo (camino feliz)

```mermaid
sequenceDiagram
  participant AU as Automation
  participant AG as Agenda
  participant PY as Payments
  participant AF as Antifraude
  participant PE as Pey
  participant CA as Cash/Accounting
  AU->>AU: solicitud PENDING→AWAITING_PAYMENT (CAS)
  AU->>PY: request.resolved (+depositCents, eventId)
  PY->>PY: intent ASSESSING (único por solicitud y por eventId)
  PY->>AF: PRE_QR (800 ms, fail-closed)
  AF-->>PY: ALLOW
  PY->>PY: CAS ASSESSING→ISSUING
  PY->>AG: renewHold(holdId, hasta TTL máx. del QR + margen) [TX corta de Agenda; rechaza si el hold ya venció, I12]
  AG-->>PY: renovado (o rechazado → ISSUE_FAILED)
  PY->>PE: push o QR (monto en pesos, referencia = intentId)
  PE-->>PY: charge creado (+vigencia)
  PY->>PY: ISSUED (si la vigencia real de Pey excede el hold renovado: el cargo existe, así que `CANCELLED` y a conciliación — nunca `ISSUE_FAILED`; no se renueva por segunda vez)
  PY->>AU: payment.codi.issued (solo si el intent quedó ISSUED; si quedó CANCELLED se emite payment.codi.suspended)
  Note over PE: el paciente paga en su banco
  PE->>PY: webhook firmado
  PY->>PY: TX única: bandeja PROCESSED + vínculo chargeId/MXN/cuenta + CAS ISSUED→RISK_PENDING + outbox requested
  PY->>AF: fraud.assessment.requested
  AF-->>PY: fraud.assessment.completed
  PY->>PY: TX única: fraud_reviews + revalida + CAS RISK_PENDING→PAID + ledger + outbox confirmed
  PY->>AU: payment.codi.confirmed
  AU->>AG: TX única de Automation: book(holdId) + solicitud BOOKED (CAS) + outbox
  PY->>CA: payment.codi.confirmed → ticket PEY (llave = intentId, fullyPaid=false) → payment.registered
```

## 4. Máquina de estados del `PaymentIntent`

Estados: `ASSESSING, ISSUING, ISSUED, ISSUE_FAILED, UNKNOWN*, RISK_PENDING, PAID, REVIEW_REQUIRED, EXPIRED, CANCELLED, CLOSED*` (*`UNKNOWN` y `CLOSED` los agrega M-unknown; hoy el `CHECK` los rechaza). `CLOSED` es terminal y solo se permite cuando se documentó que el intento no liquidó y que el QR ya no es cobrable; resolver el caso comercial sin esa evidencia no basta; solo desde `CLOSED` o `ISSUE_FAILED` puede crearse un intent nuevo para la misma solicitud.

| Desde | Hacia | Dispara | Guarda adicional |
|---|---|---|---|
| (nuevo) | ASSESSING | `request.resolved` con anticipo | únicos: `(appointment_request_id, attempt_number)`, `source_event_id`, un solo intent «vivo» por solicitud (todo estado salvo `ISSUE_FAILED` y `CLOSED`). Un replay recupera el intent existente; **nunca** calcula un intento nuevo. Un reintento legítimo es un comando `payment.retry.requested` emitido por Automation (A6) con su propia llave de idempotencia; Payments no reintenta por sí mismo |
| (nuevo) | (sin intent) | `request.resolved` con `now > validUntil` (entrega tardía o replay desde DLQ; N-24, O-3) | **no se crea intent ni fila en `payment_intents`**, sin PRE_QR ni Pey: se inserta `payments.consumed_commands(command_id = eventId, outcome = REJECTED_EXPIRED)` y se emite `payment.codi.failed(requestId, intentId = UUIDv5(eventId), attemptNumber = 1, motivo = REQUEST_EXPIRED)` en la misma TX (**N-27:** un `request.resolved` siempre inicia el intento 1; **orden obligatorio en B6:** primero `INSERT consumed_commands … ON CONFLICT`, después la comprobación de caducidad, para que la reentrega tardía de un evento ya procesado no emita un `failed` sobre una solicitud con intent vivo; el `failed` reemitido usa un `eventId` determinista = UUIDv5(`eventId` original, `failed`)). El `intentId` es determinista y nunca existe en Payments; Automation lo adopta y lo retira como cualquier fallo terminal. Así no hay que llenar las columnas `NOT NULL` de `payment_intents` (`patient_id`, `patient_hmac`, `channel`, `amount_cents`) ni se contamina `patientUnpaidIntents24h`; un replay devuelve el mismo `outcome` y reemite el mismo `failed` idempotente |
| (comando) | (sin intent) | `payment.retry.requested` con `now > validUntil` (el del hold nuevo; N-24) | no se crea intent; se inserta `payments.consumed_commands(outcome = REJECTED_EXPIRED)` y se emite `payment.retry.rejected` en la misma TX; un replay del comando devuelve el mismo `outcome` |
| ASSESSING | ISSUING | PRE_QR ALLOW | CAS |
| ASSESSING | ISSUE_FAILED | PRE_QR REVIEW/BLOCK/timeout/401/422 | `failure_reason` |
| ISSUING | ISSUE_FAILED | `renewHold` rechazado (incluido hold vencido aunque siga `ACTIVE`: `failure_reason = HOLD_EXPIRED`; aún no se llamó a Pey), o rechazo definitivo de Pey que garantiza que no creó cobro. **`ISSUE_FAILED` solo cuando está probado que no existe cargo** | código normalizado |
| ISSUED (o ISSUING con respuesta de Pey que confirma el cargo) | CANCELLED | Pey creó un cargo que no sirve (p. ej., su vigencia excede el hold renovado) o cancelación explícita. **Una cancelación local con Pey sin responder NO pasa a `CANCELLED`: el intent permanece en `UNKNOWN` hasta reconciliar (N-16)** | sigue `CANCELLED→CLOSED/REVIEW_REQUIRED` con `getCharge`; el índice sigue bloqueando (R-02) |
| ISSUING | (sin cambio) | webhook válido recibido mientras el intent está en `ISSUING` (todavía no existen `pey_charge_id`/`expires_at` para validarlo) | el webhook queda `RECEIVED` y se reprocesa tras `ISSUED` (F-04) |
| UNKNOWN | RISK_PENDING | webhook válido vinculado por referencia comercial/`chargeId` mientras el intent está en `UNKNOWN` | se aplica `UNKNOWN→RISK_PENDING` (R-04a) |
| ASSESSING / ISSUING | ISSUE_FAILED / UNKNOWN | B12: intent huérfano tras caída (más de N s) | `ISSUING`→`UNKNOWN`; `ASSESSING`→reevaluar PRE_QR (idempotente, con `requestId` de PRE_QR = UUIDv5(`intentId`)) o `ISSUE_FAILED` (R-04b). **N > timeout de `renewHold` + timeout total de `PeyClient` + margen** (F-05); si el CAS `ISSUING→ISSUED` de B6 falla con respuesta de Pey, persiste `pey_charge_id` sobre `UNKNOWN` |
| RISK_PENDING | REVIEW_REQUIRED | B12: sin `completed` del antifraude en X min | caso `FRAUD_TIMEOUT` (R-04c) |
| REVIEW_REQUIRED | PAID | override D5 (CAS, nota, rol administrador, bitácora) tras revisión, **solo si existe una transacción `PRIMARY` en el ledger o `paid_at`/`paid_amount_cents` en el intent (pago ya liquidado y registrado; O-Q)** | emite `confirmed` (R-04d) |
| ISSUING | UNKNOWN | timeout, desconexión o respuesta ambigua de Pey | nunca se reemite a ciegas |
| ISSUING | ISSUED | Pey confirma charge | guarda `pey_charge_id`, `expires_at` |
| UNKNOWN | ISSUED / ISSUE_FAILED / REVIEW_REQUIRED | conciliación: `PeyClient.getCharge` por referencia comercial (`intentId`) con resultado concluyente. **«No existe» es concluyente solo si Pey garantiza idempotencia por `intentId` o tras una ventana mínima confirmada por Pey (Q-P1); si no → `REVIEW_REQUIRED`** | si Pey no permite consultar por referencia estable → `REVIEW_REQUIRED` manual, no reintento (R-05) |
| ISSUED | RISK_PENDING | webhook válido: `chargeId` = intent, estado liquidado, `MXN`, cuenta de la clínica, monto exacto, `paidAt ≤ expires_at` | misma TX que bandeja y outbox |
| ISSUED | EXPIRED | job de expiración | solo si `now > expires_at + gracia` (configurable; valor inicial 120 s, a fijar con la ventana de entrega y el desfase de reloj confirmados por Pey) y no hay fila `RECEIVED`/`FAILED` para ese `chargeId` ni fila `UNPARSEABLE` sin resolver; antes de cerrar, B12 consulta `getCharge` si Pey lo permite; CAS. La gracia es margen operativo: la autoridad temporal es `paidAt` |
| EXPIRED / CANCELLED | CLOSED | `getCharge` concluyente: sin pago y QR ya no admite pago | libera el índice de intent vivo; habilita un intent nuevo. Ningún cierre libera el índice sin esa prueba |
| EXPIRED / CANCELLED | REVIEW_REQUIRED | `getCharge` no disponible o no concluyente (Q-P1) | conciliación manual; sin reintento automático |
| REVIEW_REQUIRED | CLOSED | el rol autorizado documenta (nota + bitácora + evidencia) que el intento **no liquidó y que el QR ya no es cobrable** | libera el índice; resolver el caso comercial sin esa evidencia no basta |
| EXPIRED | RISK_PENDING | llega pago con `paidAt ≤ expires_at` (webhook retrasado) | se persiste en el ledger y pasa a `RISK_PENDING`; la **disponibilidad del hold la decide A5** con `bookPaidHold` (si ya no hay horario → `booking.failed` + caso `SLOT_LOST`); Payments no decide `SLOT_LOST` (F-04) |
| ISSUED | CANCELLED | cancelación explícita | CAS |
| RISK_PENDING | PAID | `completed` ALLOW + revalidación (monto, hold, estado, `chargeId`) | una sola vez; escribe `confirmed` |
| RISK_PENDING | REVIEW_REQUIRED | `completed` REVIEW/BLOCK | caso `FRAUD_*` |
| EXPIRED | REVIEW_REQUIRED | llega un pago con `paidAt` posterior a la vigencia | caso `LATE` (`CANCELLED` se rige por la fila siguiente; F-04) |
| CANCELLED | (sin cambio de estado) | llega un pago válido sobre un intent cancelado, **con cualquier `paidAt`** | se persiste en el ledger y se abre el caso `LATE_CANCELLED`; nunca se confirma la cita automáticamente; IT: cancelación seguida de webhook dentro de vigencia (N-16) |
| ISSUE_FAILED / CLOSED | (sin cambio de estado) | llega un pago sobre un intent que ya no es vivo | se registra en el ledger como `LATE` y se abre un caso; **`CLOSED` es terminal también para webhooks**, de modo que no choca con el índice de intent vivo (R-03) |
| cualquier estado vivo | REVIEW_REQUIRED | `SLOT_LOST`, `AMOUNT_MISMATCH`, `DUPLICATE` | caso con dinero registrado en el ledger |

La elegibilidad temporal se decide con `paidAt` (de Pey: webhook o `getCharge`), nunca con el timestamp de cabecera del webhook ni con el orden de procesamiento. Un segundo pago (otra transacción Pey) sobre el mismo cobro no cambia el estado: se registra en el ledger y abre caso.

## 5. Migraciones (regla 1.7)

| Id | Módulo | Contenido | Fase | Estado |
|---|---|---|---|---|
| M1 | payments | cuentas Pey por clínica y política de anticipo (incluye `qr_ttl` configurable, ≤ vigencia máxima de Pey y `cash_bank_account_id` de la cuenta CoDi: B10 lo envía para que Accounting no cargue a «Bancos» genérico y se pueda conciliar) | 1 | pendiente (B2) |
| M2 / M3 | payments | `payment_intents`, `fraud_reviews` / `pey_webhook_inbox` | — | HECHAS |
| **M-unknown** | payments | `ALTER` del `CHECK` de estados; **`payments.consumed_commands(command_id PK, outcome, request_id, reason, created_at)`** (F-02: un comando rechazado no inserta intent, así que ni `source_event_id` ni el índice lo deduplican; el rechazo y la creación insertan aquí en la misma TX que el outbox; un replay del comando devuelve el mismo `outcome`, nunca crea el intent rechazado); `CHECK` +`UNKNOWN` +`CLOSED`; índice único parcial: un solo intent vivo por solicitud (todo estado salvo `ISSUE_FAILED` y `CLOSED`, de modo que `EXPIRED`, `CANCELLED`, `REVIEW_REQUIRED` y `PAID` siguen bloqueando); `source_event_id UUID` con índice único; `patient_hmac_kid` (versión de llave HMAC) | **0** | pendiente (antes de B6) |
| ~~M-agenda~~ | agenda | **RETIRADA en ronda 2**: sin `appointment_id` en holds. La idempotencia de `book` se logra con una sola TX en A5 (ver E8); un hold `CONSUMED` con solicitud sin `BOOKED` no puede existir porque ambos commits son atómicos | — | retirada |
| M5 | automation | estados `AWAITING_PAYMENT`, `PAYMENT_FAILED`, `PAYMENT_BOOKING_FAILED`, datos del anticipo, `active_intent_id`/`active_attempt`, **`valid_until timestamptz`** (cota de pago, I12), **`payment_event_adopted boolean`** (TRUE en el mismo `UPDATE` de todo evento de pago que se **aplica** al intento activo —adopción, vínculo o coincidencia con el `intentId` fijado por el comando de reintento—; los no-op no la tocan; vuelve a FALSE en el CAS de reintento y en la entrada a `AWAITING_PAYMENT`; es el predicado del barrido, en lugar de `active_intent_id IS NULL`, porque el `activeIntentId` propuesto por el comando de reintento existe antes que cualquier intent) y **`automation.consumed_events(event_id PK, created_at)`** (inbox real de los consumidores A4/A5: hoy no existe ninguna tabla de inbox en Automation; las únicas deduplicaciones del repositorio son la bandeja de Pey y `billing.stripe_applied_invoices`, y Accounting usa `source_event_id`) | 0 | pendiente (A1) |
| M4 | cash | `source` (`MANUAL`/`PEY`) y `source_ref` (intentId) con índice único parcial para `PEY`; `cash_session_id` admite NULL solo para `PEY`; `cash_payment_lines.method` CHECK +`CODI`; `created_by_staff_id` NULL solo si `source='PEY'` (CHECK); **código:** `CODI` en `PaymentMethod` y DTO; `TicketEntity` (`cash_session_id` y `created_by_staff_id` hoy `nullable=false`) permite nulos solo para PEY; el mapper (`CashDomainConfig`) transporta `source/source_ref`; B10 usa el puerto de sistema, sin caja abierta ni cuenta bancaria (la ruta normal de `TicketService` exige ambas para todo método no efectivo) y verifica que CODI no se contabiliza como efectivo en el cierre; `patient_id` sigue `NOT NULL` | 2 | pendiente (B10) |
| **M-casos** | payments | casos de revisión (tipo, `intent_id`, nota, bitácora) con **unicidad por transacción**; **ledger append-only `payment_transactions`** (`transaction_id` único, `intent_id`, `charge_id`, `amount_cents`, `currency`, `paid_at`, clase `PRIMARY/DUPLICATE/LATE`; nunca se actualiza); **`payment_refunds`** (no en el ledger): `refund_id`/llave idempotente única, `transaction_id`, monto en centavos, moneda, fecha, referencia o comprobante externo, actor, resultado e historial de estados; la conciliación verifica que lo devuelto acumulado no exceda el cobro. Debe existir **antes de B14**; en Gate 1, B9 persiste el cobro primario en las columnas ya existentes de `payment_intents` (`pey_transaction_id`, `paid_amount_cents`, `paid_at`) y M-casos hace backfill idempotente de las transacciones primarias desde M2 y reprocesa desde la bandeja M3 **todas** las transacciones recibidas antes de B14 (incluidas las secundarias de Gate 1); `transaction_id` único deduplica y todo conflicto compara los campos inmutables y falla explícitamente si difieren; Gate-P verifica que bandeja, ledger y conciliación externa coincidan sin filas pendientes | 2 | pendiente (B14/B11) |
| M6, M7 | automation | cotizaciones, OpenRouter | P1 | pendiente (A8) |

Las migraciones aplicadas no se editan. `spring.flyway.out-of-order: true` es red de seguridad, no sustituye el orden de integración.

## 6. Concurrencia y atomicidad — matriz de escenarios

| # | Escenario simultáneo | Mecanismo | Hoy |
|---|---|---|---|
| E1 | Mismo webhook entregado 2 veces o en paralelo | `webhook_id` PK + único `(transaction_id, event_type)`; `ON CONFLICT DO NOTHING` | HECHO |
| E2 | Dos pagos distintos del mismo cobro | CAS ISSUED→RISK_PENDING solo gana el primero; el segundo → ledger `DUPLICATE` + caso único por `transaction_id` | FALTA |
| E3 | Webhook vs job de expiración | CAS + gracia + no expirar con webhook `RECEIVED` pendiente + `paidAt ≤ expires_at` (transición EXPIRED→RISK_PENDING) | FALTA |
| E4 | Reemisión: dos intents vivos por solicitud | índice único parcial (M-unknown) | FALTA |
| E5 | `request.resolved` repetido o replay tardío desde DLQ | `source_event_id` único + único `(solicitud, intento)`; replay recupera el intent | PARCIAL |
| E6 | `completed` repetido | único `ux_fraud_reviews_post_webhook_correlation` + CAS a PAID | PARCIAL |
| E7 | `payment.codi.confirmed` repetido (reenvío, replay) | Cash: M4 (único `source_ref` = intentId) y puerto de sistema (no `registerTicket`, que exige usuario y caja abierta y firma con UUID aleatorio). El evento `payment.registered` se escribe en el outbox **dentro de la misma TX que crea el ticket**, así que un replay no crea ticket ni segundo evento; Accounting conserva `source_event_id UNIQUE` como red. No se necesita UUID v5 | FALTA |
| E8 | `book(holdId)` repetido o commit parcial | A5 en una sola TX local de Automation (patrón de `TransactionalAppointmentRequestUseCase`: Agenda + solicitud + outbox comparten commit): `book` + CAS `AWAITING_PAYMENT→BOOKED` + outbox. Si la TX revierte, el hold sigue `ACTIVE` y el reintento funciona; un replay tras `BOOKED` es no-op por CAS de la solicitud. Para un pago confirmado, A5 usa un camino propio (`bookPaidHold`): si el hold está `ACTIVE` pero vencido y, **bajo el bloqueo del médico**, no hay cita ni otro hold solapado **y el inicio de la cita sigue en el futuro**, se agenda igual (hoy `SlotHold.Status` solo tiene `ACTIVE/RELEASED/CONSUMED`: la expiración no está persistida y `bookHeldSlot` rechaza todo hold vencido; si se agrega un estado `EXPIRED` por barrido, se añade al modelo de Agenda y `bookPaidHold` lo lee; nunca se revive `RELEASED` ni `CONSUMED`) (el margen de 10 min no cubre el antifraude asíncrono, el relay, A5 y posibles DLQ). `SLOT_LOST` solo si otro ocupó el horario. **F-07:** `bookHeldSlot` ya convierte `IllegalArgumentException`/`IllegalStateException` en `SlotUnavailableException` y restaura el hold (`OnlineBookingService.java:132-134`), de modo que una cita pasada llegaría como «cupo no disponible» y el caso se clasificaría mal: `bookPaidHold` valida bajo el bloqueo del médico y devuelve un **resultado tipado** (`SLOT_TAKEN`, `START_IN_PAST`, `DOCTOR_INACTIVE`, `HOLD_RELEASED`); la creación de la cita va en un savepoint (un error SQL aborta la TX de PostgreSQL y es técnico). **N-17/N-19:** cualquier otro fallo de booking tras `PAID` (cita en el pasado, rechazo de Agenda, etc.), tras comprobar que no existe la cita, publica `appointment.booking.failed` y abre el caso con disposición contable. **Para que ese evento sobreviva:** A5 ejecuta el intento de reserva con las excepciones de **negocio** (`SlotUnavailableException`, `IllegalArgumentException` por cita pasada y equivalentes) convertidas en un **resultado**, dentro de un savepoint (`PROPAGATION_NESTED`) o tras una validación previa bajo el bloqueo del médico; con ese resultado la TX exterior **sí hace commit** del inbox, el CAS de la solicitud (`AWAITING_PAYMENT→PAYMENT_BOOKING_FAILED`) y el outbox de `booking.failed`. Solo los errores **técnicos** revierten todo y se reintentan. El ACK ocurre después del commit; IT prueba una cita pasada, el caso resultante y la redelivery. (Hoy el adaptador solo traduce `SlotUnavailableException` y `AppointmentService` lanza `IllegalArgumentException` para citas pasadas.) IT-12 cubre pago en TTL−1 con retraso del broker y un evento procesado después de la hora de inicio. **Condición (N-10):** el listener RabbitMQ de `payment.codi.confirmed` solo delega a un handler `@Transactional`. Una única TX local inserta el inbox con `eventId` único, consume el hold y crea la cita, aplica el CAS de la solicitud a `BOOKED` y escribe el outbox; inbox, Agenda, solicitud y outbox usan el mismo DataSource y transaction manager; el ACK de Rabbit ocurre después del commit. Un replay posterior al commit es no-op por inbox; un fallo previo al commit revierte todo. IT-12 prueba el fallo entre `book` y `BOOKED` y el commit seguido de fallo antes del ACK. Si A5 deja de compartir base/TX con Agenda, se reabre la migración `appointment_id` en holds | FALTA |
| E9 | Dos pacientes por el mismo horario | `pg_advisory_xact_lock` por médico (CLINYA-87) | HECHO |
| E10 | Médico acepta vs barrido de 24 h | upsert ciego hoy; CAS en `PENDING→AWAITING_PAYMENT/BOOKED/EXPIRED` y `OPTIONS_PROPOSED→AWAITING_PAYMENT/BOOKED/EXPIRED` (C-3); **el barrido de `AWAITING_PAYMENT` usa el predicado único de I12 y libera `holdId`**; el barrido toma `PENDING`, `OPTIONS_PROPOSED` y `AWAITING_PAYMENT` vencido, **con una TX por solicitud** y el orden de §6.1 (hoy `expireOverdue` procesa todo en una sola TX, lo que viola la regla 1 de §6.1) | FALTA |
| E11 | Cierre de caja concurrente con ticket PEY | PEY sin sesión, excluido del efectivo | por M4 |
| E12 | Clínicas/pacientes distintos | filas independientes; bloqueos por intent, médico y clínica (folio de Cash, breve) | HECHO |
| E13 | `renewHold` vs `releaseHold` / `bookHeldSlot` / expiración | todas las mutaciones del hold toman el mismo bloqueo por médico y hacen CAS desde `ACTIVE`; **`renewHold` solo renueva si `expires_at > now` (reloj y conversión de I11) y el horario sigue libre bajo el bloqueo del médico, y fija `expires_at = max(actual, solicitado)` (nunca acorta): un hold vencido, aunque siga `ACTIVE` porque la expiración no se persiste, no se renueva (N-23; distinto de `bookPaidHold`, E8, que sí admite un hold vencido con un pago ya confirmado)**; ningún upsert revive un hold `RELEASED`/`CONSUMED` (hoy `releaseHold` no bloquea y `save` pisa estado y vigencia) | FALTA |
| E14 | Pérdida u orden de eventos en el relay | `send` espera el confirm correlacionado y verifica que no hubo return; nack o timeout lanzan excepción (el relay conserva `markFailed` + `break`). **Antes de activar `mandatory` (R-01):** inventario de cada routing key publicada; las que hoy no tienen consumidor (verificado: `appointment.confirmed` no está enlazada a ninguna cola y no existe `mandatory` ni exchange alterno en el repositorio) se enlazan **con bindings explícitos** (una sola vía; sin alternate-exchange, que dependería de una política operativa fuera del repositorio y de redeclarar el exchange, lo que falla con `PRECONDITION_FAILED`) a una cola `domain.unconsumed` con TTL (7 días) y longitud máxima, **con alerta si tiene mensajes y procedimiento de replay documentado** (es un buzón temporal, no un archivo); IT-12a verifica que **toda** constante de `DomainEventRoutingKeys` tiene binding. **Tras N fallos correlacionados del mismo evento (return, NACK o timeout repetido) se aparta como `dead`, se alerta y el relay continúa con la fila siguiente; `break` solo ante indisponibilidad global del broker (error de conexión/canal)**, para que un solo evento no bloquee el outbox compartido de toda la aplicación; IT-12a prueba que la fila siguiente se entrega tras un evento que falla repetidamente. Los mensajes sin ruta publicados antes de este cambio ya pudieron perderse (el relay borra la fila al marcarla publicada) y no se recuperan; las colas de los eventos nuevos de Payments se declaran en B6/B9 aunque su consumidor llegue después. MVP: `batch-size=1` repetido mientras haya filas con un **tope inicial de 20 publicaciones por ciclo** y timeout de confirm de 3 s; criterio de aceptación provisional (a medir en Gate 2, no bloquea Gate 1): ráfaga de 20 eventos con cola pendiente < 50 filas y latencia de publicación p95 < 5 s; no se aumenta el lote hasta cumplirlo (R-14) (no aumentar el lote ni desplegar un segundo relay sin medir la espera total y revisar el lease); relay único en MVP (lease por agregado diferido, ver §14); consumidores sin supuesto de orden | FALTA |

**IT-12a (antes de Gate 1):** DST, E4, E5, E14 (cada routing key existente, timeout, nack, return, NACK repetido); el rendimiento del relay se mide en Gate 2; **IT-12b (Gate 3):** el resto. **IT-12 (concurrencia):** N hilos reales contra PostgreSQL y RabbitMQ para E2, E3, E4, E5, E6, E7, E8, E10, E13 y E14 (E14: enrutamiento sin cola enlazada, nack, timeout del confirm y ACK seguido de rollback de la TX); cada caso termina con un solo ticket, un solo asiento, un solo `PAID` y un solo `confirmed`.

### 6.1 Reglas de transacción y orden de bloqueos (obligatorias)
1. **Orden global:** (a) leer `doctorStaffId` sin bloqueo; (b) advisory lock por clínica/médico; (c) fila del hold `FOR UPDATE`; (d) fila de la solicitud; (e) fila del intent. Nadie toma un recurso anterior de la lista mientras sostiene uno posterior.
2. **B6** confirma `ISSUING` en una TX corta y la cierra **antes** de llamar a Agenda; `renewHold` es una TX corta de Agenda; la llamada a Pey ocurre sin TX ni bloqueos de base. Ninguna fila de Payments se mantiene bloqueada durante una llamada a Agenda o a Pey.
3. **A5** (en Automation) toma, dentro de su TX, los recursos de Agenda según el orden y no bloquea el intent de Payments (no lo conoce: solo recibe `confirmed`).
4. Todo mutador del hold (renew, release, book, expiración) usa el mismo orden y hace CAS desde `ACTIVE`.
5. El CAS de Payments es sobre una sola fila y no abarca llamadas HTTP; el estado ambiguo de una llamada externa se modela con `UNKNOWN`, no con una TX larga.
6. Con varios holds en una misma TX (p. ej. `chooseOption`: la opción elegida más las liberadas), rige el bloqueo por médico y, dentro de él, el orden por `id` del hold (O-L).

## 7. Discrepancias del plan v3 y su resolución

| Id | Discrepancia | Resolución | Tarea |
|---|---|---|---|
| D-1 | B6 consume `depositCents` pero v3 no lo hace depender de A1 | B6 depende de A1 y de M-unknown | A1, B6 |
| D-2 | El hold puede vencer con el pago en vuelo | La renovación la hace Payments (B6) antes de emitir a Pey, con `qr_ttl` de política (≤ vigencia máxima de Pey) + margen (propuesta 10 min); el QR no se expone hasta confirmar la renovación; si la vigencia real de Pey excede el hold renovado, el cargo ya existe: el intent pasa a `CANCELLED` (no a `ISSUE_FAILED`) y sigue la conciliación con `getCharge`; Pey no cancela por API (hipótesis hasta el B3-spike), por lo que el índice de intent vivo sigue bloqueando un cobro nuevo hasta probar que el cargo no es cobrable (no hay segunda renovación); un pago tardío después de perder el hold se registra en el ledger y abre `SLOT_LOST` | B6, A1 |
| D-3 | Si `book()` falla tras `PAID`, nadie abre el caso | Evento nuevo `appointment.booking.failed(intentId, holdId, motivo)` → caso (`SLOT_LOST` u otro motivo), ante **cualquier** fallo de booking y solo tras probar que no existe la cita | A5, B11 |
| D-4 | B14 debe leer el hold en Agenda | Puerto de salida de solo lectura en Payments con adaptador hacia Agenda, por id | B14 |
| D-5 | Webhook sin transacción única | Bandeja `PROCESSED` + vínculo + CAS + outbox en una TX; prueba que aborta a la mitad | B8 |
| D-6 | `BLOCK` post-pago con dinero recibido, Pey sin devolución por API | Procedimiento de reembolso manual por la clínica en `docs/antifraude.md`; el ledger/caso guarda el estado; override D5 solo con nota, rol administrador y bitácora | B11 |
| D-7 | `RISK_PENDING` atascado | Job de B12 + alerta in-app (D6) si supera 5 min | B12 |
| D-8 | `UNKNOWN` no existe en el `CHECK` | M-unknown en Fase 0 | M-unknown |
| D-9 | Contabilidad del anticipo (D7 de v3) | Accounting ya acredita `ANTICIPOS_PACIENTES` cuando `fullyPaid=false` y `INGRESOS_SERVICIOS` cuando es `true`. B10 emite `fullyPaid=false` para el anticipo; sin cambios en Accounting. La reclasificación a ingreso al prestar el servicio queda en backlog y su tratamiento contable lo decide Contabilidad | B10 |
| D-10 | Cobro real antes de los consumidores (IT11 en Fase 1) | IT11 = **smoke controlado** (cuenta/llave del equipo, monto acotado, sin pacientes, conciliación manual aprobada). Cobro a **pacientes reales** solo en Gate-P (§8) | IT11, Gate-P |

## 8. Tareas, dependencias y responsables

| Fase | Tarea | Jira | Rol | Depende de | Migración | Notas de aceptación |
|---|---|---|---|---|---|---|
| 0 | M-unknown | (nueva) | Líder | B4 | M-unknown | CHECK +`UNKNOWN`/`CLOSED`, índice de intent vivo, `source_event_id`, `patient_hmac_kid`; prueba con base vacía y con datos |
| 0 | A1 `AWAITING_PAYMENT`, `PAYMENT_REQUIRED`, `PAYMENT_FAILED`, `PAYMENT_BOOKING_FAILED` (en M5), `renewHold` y mutaciones de hold con bloqueo + CAS (§6.1), `depositCents` + `eventId`; **amplía el contrato de `request.resolved` con `holdId`, `doctorStaffId`, `depositCents` y `validUntil` (instante UTC = `expires_at` del hold convertido con la función de I11, sin margen; ver I12; N-22/N-23)** (hoy el evento trae solo `eventId, clinicId, requestId, conversationId, outcome, doctorName, start, end, reason, options, occurredAt`) **y un outcome nuevo `PAYMENT_REQUIRED`** (hoy `BOOKED/REJECTED/OPTIONS_PROPOSED/EXPIRED`): Automation no confirma la cita al paciente hasta `payment.codi.confirmed` (`ConversationService` debe tratar el outcome nuevo; hoy `BOOKED` confirma al instante). **El evento NO lleva `patientId`** (I9/§9). B6 obtiene `patientId` **y** el teléfono mediante un puerto de lectura propiedad de Automation, invocado solo con `requestId`: Automation lee sus propios datos y Payments no accede a sus tablas ni crea FK (regla 1.6). `holdId`, `doctorStaffId` y `depositCents` sí viajan en el evento; el `patientId` no pasa a eventos, logs ni errores; B10 obtiene el `patientId` por un puerto Payments→Cash con `intentId`. Los mensajes antiguos del outbox sin los campos nuevos se procesan con compatibilidad y **nunca** crean un intent por defecto; se actualizan constructores y pruebas (`AppointmentRequestService.java:267-269`); documento 1.5. **N-25/C-1/O-7:** `SlotBookingPort.hold` deja de devolver solo `UUID` y devuelve `HoldInfo(holdId, expiresAt)` (hoy `SlotBookingPort.java:13` y `SlotBookingAdapter.java:31` descartan `expiresAt`): cambio de contrato dentro del paquete 1.3 (1), regla 1.5. Automation persiste `valid_until` (M5) en la TX de cada CAS de entrada a `AWAITING_PAYMENT`; `activeAttempt` inicial = 0 (C-4). **Al pasar `PENDING→AWAITING_PAYMENT`, A1 renueva el hold hasta `now + ventana_de_pago` (configurable; valor inicial 30 min; nunca acorta, E13)** para que un anticipo aceptado cerca del fin del hold de 24 h (`AppointmentRequestService.java:36`) no nazca vencido; `valid_until` es el `expires_at` resultante. `ventana_de_pago` es un piso (el `max` de E13 conserva un hold más largo); el hold del reintento se crea con TTL = `ventana_de_pago`; validación de configuración: `ventana_de_pago > M_barrido + N`; un `renewHold` rechazado en este paso se mapea a «la solicitud venció», no a fallo técnico. **C-3:** `chooseOption` (`AppointmentRequestService.java:100-116`, que hoy llama a `booking.book` sin política de anticipo; `ConversationService.java:368-377`; `ChooseProposalTool.java:59`) deja de agendar directo cuando la política exige anticipo: aplica el CAS `OPTIONS_PROPOSED→AWAITING_PAYMENT`, en una sola TX: renueva primero el hold de la opción elegida a `now + ventana_de_pago`; solo si la renovación tiene éxito libera las demás, limpia `proposedOptions`, actualiza **`hold_id`, `start` y `end` de la solicitud** con los de la opción elegida (`AppointmentRequest.copy` conserva siempre los originales, y los consumen `request.resolved`, la confirmación al paciente y el `holdSlot` del reintento; C-5) y emite `request.resolved(PAYMENT_REQUIRED)` con ese `holdId`, su `start`/`end` y su `validUntil`; si el hold elegido ya venció, la opción se trata como ocupada (`dropTakenOption`) y, como todas las opciones comparten TTL (se crean en la misma TX de `proposeOptions`), el flujo existente las va descartando hasta `declineOptions` con el mensaje de «opciones vencidas»; la solicitud sigue en `OPTIONS_PROPOSED` hasta entonces (O-O); `ConversationService` y `ChooseProposalTool` tratan el resultado «pago pendiente» sin confirmar la cita; sin anticipo obligatorio el comportamiento no cambia. **La función que decide si hay anticipo devuelve «sin anticipo» cuando `replacesAppointmentId != null` mientras el Líder no decida lo contrario (O-M/reprogramaciones).** El barrido de E10 libera `holdId` también en `AWAITING_PAYMENT` (`releaseHoldsOf`, `AppointmentRequestService.java:258-264`, hoy solo lo libera en `PENDING`) | CLINYA-73 | Líder | G0 | M5 | E10, E13; sin upsert ciego |
| 0 | B5 `FraudAssessmentPort` + HTTP + stub + topología | CLINYA-65 | Líder | K0 | — | contrato `docs/contracts/antifraud` |
| 0 | **B3-spike** lectura de la documentación de Pey (sin código): campos firmados (`paidAt`, moneda, cuenta), vigencia máxima, idempotencia, `getCharge`, secreto de webhook por cuenta (Q-P2) | (parte de B3) | Líder + Dev-Payments | — | — | desbloquea B8/B16; resultados a §10.1; **go/no-go documentado antes de iniciar B6/B8** (si Pey no ofrece idempotencia ni consulta concluyente, se revisan los estados `UNKNOWN`/`CANCELLED`/`REVIEW_REQUIRED` de §4 y se decide la operación manual antes de implementar); no bloquea M-unknown ni A1 |
| 0 | B8 outbox de Payments + `requested`; vínculo del webhook con intent | CLINYA-67 | Líder | B7, M-unknown, B3-spike | — | D-5; `chargeId`, `MXN`, cuenta, estado liquidado |
| 0 | **B15** endurecimiento de `clinerya-messaging`: `send` espera confirm correlacionado y verifica returns (nack/return/timeout → excepción); lote pequeño; sin payload a ningún nivel de log; inventario de routing keys, cola `domain.unconsumed`, estado `dead` con alerta (verificar que el esquema del outbox lo admite), `batch-size=1` en bucle con tope de 20, timeout de confirm 3 s; IT-12a (antes de Gate 1) publica **cada** routing key existente, verifica que cada routing key nueva tenga su cola con `x-dead-letter-exchange` y el binding en `jclinical.dlx` (la política actual de reintentos republica a la DLX sin confirm: `RabbitListenerRetryConfig.java:27-53`), alerta si la profundidad de `payment.*` en la DLQ es > 0, comprueba que un timeout no borra el outbox y que un evento que falla repetidamente no bloquea el siguiente; la medición de rendimiento pasa a Gate 2; en paralelo a Payments | (nueva) | Líder | — | — | E14; IT-12; requiere 1.3 y documento 1.5 |
| 1 | B2 cuenta y política, `quoteDeposit`, `qr_ttl` | CLINYA-56 | Dev-Payments | B1 | M1 | monto ≤ límite CoDi vigente (§10) |
| 1 | B3 `PeyClient` push/QR + **`getCharge`**; spike con la documentación de Pey y WireMock | CLINYA-64 | Dev-Payments | B1 | — | confirmar: idempotency key, campos firmados (`paidAt`, moneda, cuenta), vigencia máxima de QR, consulta por referencia. **Sin cobro real aquí**: el único cobro real previo a pacientes es IT11 |
| 1 | K1–K5 Antifraude (incluye `patient_hmac_kid` en el contrato) | CLINYA-53/54/61/62/63 | Dev-Antifraude/Cash | K0 firmado | — | sin PII en logs |
| 1 | B6 listener → ASSESSING→ISSUING→renewHold→Pey→ISSUED; `UNKNOWN`; produce `issued/failed/suspended` | CLINYA-66 | Dev-Payments | B2, B3, B3-spike (go/no-go), B4, B5, A1, M-unknown | — | E4, E5; sin reemisión ciega; comprueba `now ≤ validUntil` antes de PRE_QR y de crear el intent (comprobación temprana; la barrera es `renewHold`, I12; N-22/N-23); PRE_QR BLOCK → `ISSUE_FAILED` **con evento `failed`** (si no, la solicitud quedaría en `AWAITING_PAYMENT` indefinidamente) |
| 1 | **B6b** consumidor de `payment.retry.requested`: usa el `intentId` impuesto, aplica el índice de intent vivo y emite `payment.retry.rejected` o crea el intent; deduplica con `payments.consumed_commands`; si `now > validUntil` (el del hold nuevo) responde `REJECTED_EXPIRED` sin crear intent (N-24) | (parte de B6) | Dev-Payments | B6, M-unknown | — | N-20/N-21, F-02, F-03; IT: replay del comando tras `rejected` |
| 1 | B9 `completed` → PAID o `REVIEW_REQUIRED` + `failure_reason` (el caso formal lo crea B11 desde M-casos para los intents `REVIEW_REQUIRED` previos: F-06); persiste el cobro primario en columnas de `payment_intents`; `confirmed` (contrato congelado para B10/A5) | CLINYA-68 | Líder | B8, K5 | — | E6; revisión cruzada; no escribe `payment_transactions` |
| 1 | IT11 **smoke controlado** | CLINYA-69 | Todos | B6, B9, K4, B15 | — | D-10; entorno y colas **aislados**, identidad sintética, cobro autorizado del equipo, conciliación manual y reverso según procedimiento aprobado; sus mensajes no se reproducen contra datos reales; si no se puede aislar el broker, desplegar antes los consumidores idempotentes y registrar el smoke como transacción de prueba; autorización de Pey para la cuenta de pruebas |
| 2 | B14 conflictos duros + ledger + M-casos | CLINYA-75 | Dev-Payments | B7, B8, M-unknown | M-casos | E2, E3; puerto a Agenda; **ignora las filas `DUPLICATE` de la bandeja con el mismo `transaction_id`** (re-notificación de la misma transacción); el caso `DUPLICATE` solo cuando cambia el `transaction_id` (F-09) |
| 2 | B10 Cash ticket PEY (`fullyPaid=false`) + `payment.registered` | CLINYA-76 | Dev-Antifraude/Cash | B1; contrato de B9 | M4 | E7, E11; IT-07 verifica póliza y devolución; desarrollo en paralelo a B14, integración tras B9 |
| 2 | B11 casos de revisión | CLINYA-77 | Líder | B14 | — | D-3, D-6 |
| 2 | B12 jobs expire/reconcile + métricas | CLINYA-78 | Dev-Payments | B3, B6, B8, B11 | — | E3, D-7; consulta `getCharge` antes de cerrar un vencido ambiguo; `UNKNOWN`→conciliación |
| 2 | A3 `quoteDeposit` en chatbot | CLINYA-74 | Dev-Payments | B2 | — | el LLM no recibe ni aporta montos |
| 2 | A4 consumidores en Automation: `payment.codi.issued/suspended/confirmed/failed` | CLINYA-79 | Líder | A1 | — | idempotentes (I6); **R-06:** evento nuevo `payment.codi.failed(requestId, intentId, attemptNumber, motivo)` → CAS `AWAITING_PAYMENT→PAYMENT_FAILED` **condicionado a `activeIntentId = event.intentId`** (la solicitud guarda el intent vigente; un evento de un intento anterior que llega tarde, sin supuesto de orden, no cierra el intent nuevo ni libera su hold: se descarta como no-op), libera el hold y notifica al paciente; **toda mutación de A4/A5 por eventos de pago lleva la misma guarda de `intentId` vigente** (N-18). **Definición (N-18):** A1 persiste en la solicitud `activeIntentId` y `activeAttempt`. Como `request.resolved` no lleva `intentId`, **todos** los eventos de pago (`issued`, `suspended`, `confirmed`, `failed`) llevan `intentId` y `attemptNumber`. Regla de A4/A5, con CAS: evento con `attemptNumber` mayor que `activeAttempt` → se adopta (`activeIntentId`/`activeAttempt` se actualizan; así se asocia el primer intento) y se aplica; **igual número y `activeIntentId IS NULL` → el evento vincula su `intentId` con `UPDATE … WHERE active_intent_id IS NULL` y se aplica (vale para el primer intento: `activeAttempt` inicial = 0 y `request.resolved` genera el intento 1; en un reintento el comando ya fijó `activeIntentId`, así que su primer evento cae en «igual y mismo `intentId` → se aplica»; C-4)**; igual y mismo `intentId` → se aplica; menor, o mismo número con otro `intentId` → no-op. **Además**, el comando de reintento lleva un `intentId` generado por Automation, que Payments usa como id del intent nuevo: Automation lo fija como `activeIntentId` en la misma TX del CAS, de modo que el vínculo existe antes de cualquier evento. `confirmed` y `failed` solo mutan si `activeIntentId = event.intentId`; un fallo/cierre terminal retira `activeIntentId` con CAS pero conserva `activeAttempt` (monotónico), de modo que un `failed` tardío de un intento anterior es no-op. **Protocolo de reintento (rondas 8–9) — la fila de la solicitud en Automation es el único punto de serialización:** (1) **Payments nunca crea un reintento por sí mismo** (ni B12 ni ningún job): crea el intento 1 por `request.resolved` y el intento *n+1* solo por el comando `payment.retry.requested(requestId, intentId, holdId, attemptNumber)` que Automation emite. (**F-03:** B6, B9 y B12 son los productores de `failed`/`suspended`/`issued`/`confirmed` y B6b consume `payment.retry.requested`; A4 consume `issued/confirmed/failed/suspended/retry.rejected`; el reintento "manual" con A6 diferida es una acción administrativa de A4 que emite el mismo comando; `PAYMENT_FAILED` vence por barrido a los T días y `PAYMENT_BOOKING_FAILED` es terminal y lo cierra B11.) **N-22 — caducidad del evento:** `request.resolved` y `payment.retry.requested` llevan `validUntil` (= `expires_at` del hold vigente de ese intento: el hold de la solicitud en `request.resolved` y el **hold nuevo** que toma Automation en el CAS de reintento en `payment.retry.requested`; N-25; Automation lo obtiene de `SlotBookingPort`, ver A1). **B6 y B6b comprueban `now ≤ validUntil` antes de PRE_QR y de crear el intent (comprobación temprana); la barrera autoritativa es `renewHold`, que rechaza un hold vencido (I12, E13)**. Si el evento está vencido (entrega tardía o replay desde la DLQ, incluso posterior al barrido de B12/E10), no se cobra y se sigue la ruta de §4: ni para `request.resolved` ni para `payment.retry.requested` se crea intent: se inserta `consumed_commands(outcome = REJECTED_EXPIRED)` y se emite `failed(intentId = UUIDv5(eventId), REQUEST_EXPIRED)` o `payment.retry.rejected` (§4). `failed(REQUEST_EXPIRED)` sobre una solicitud aún `AWAITING_PAYMENT` (no barrida) la adopta y la pasa a `PAYMENT_FAILED` (permite reintento); es no-op por CAS solo si la solicitud ya fue barrida o salió de `AWAITING_PAYMENT`; `retry.rejected` aplica el CAS correlacionado (vuelve a `PAYMENT_FAILED`) mientras la solicitud siga esperando y es no-op tras el barrido. El barrido de `AWAITING_PAYMENT` usa el **predicado único de I12** (`payment_event_adopted = FALSE AND now > valid_until + M_barrido`; un único margen). (2) Automation emite ese comando únicamente desde `PAYMENT_FAILED`, en la **misma TX** que hace el CAS `PAYMENT_FAILED→AWAITING_PAYMENT`, toma un hold nuevo (`holdSlot` con el `start`/`end` vigentes de la solicitud, C-5; la TX respeta el orden de §6.1: bloqueo del médico, hold, solicitud) y fija `activeAttempt = n+1` y actualiza `hold_id` al hold nuevo (O-M; si no, A5 intentaría reservar el hold anterior ya liberado); si el horario ya no está disponible, la solicitud permanece en `PAYMENT_FAILED` y se avisa al paciente para que pida un horario nuevo (O-N: `chooseOption` limpia `proposedOptions`, ya no hay un flujo de opciones al que volver) (el reintento es parte de A6; si A6 se difiere, el reintento es manual). **`payment.codi.failed` se emite solo al llegar a `ISSUE_FAILED` (probado sin cargo) o `CLOSED` (probado no cobrable): son los únicos estados terminales con reintento seguro (N-21); excepción: sin intent, el rechazo por evento vencido (`REQUEST_EXPIRED`, probado sin cargo por construcción: Payments nunca llamó a Pey).** Para `UNKNOWN`, `EXPIRED`, `CANCELLED` y `REVIEW_REQUIRED` Payments emite `payment.codi.suspended(requestId, intentId, attemptNumber, motivo)`: Automation no libera el hold ni cambia de estado, solo notifica al paciente «estamos verificando tu pago»; el intent vivo sigue bloqueando reintentos y B11 abre el caso. **Si pese a ello el índice de intent vivo rechaza el comando de reintento**, Payments emite `payment.retry.rejected(requestId, intentId, attemptNumber, motivo)`, donde `intentId` es el id **propuesto** por Automation, que **nunca llega a crearse** (Payments decide el rechazo antes del `INSERT` y escribe el evento en el outbox en esa misma TX; por tanto no puede existir un `issued` con ese `intentId`). Automation aplica un CAS correlacionado: `status = AWAITING_PAYMENT AND active_intent_id = event.intentId AND active_attempt = event.attemptNumber` → `PAYMENT_FAILED`, retirando `activeIntentId`, liberando el hold nuevo y notificando; una reentrega o un evento de otro intento falla el CAS y es no-op; `activeAttempt` no retrocede (los números pueden saltar). (3) Como un reintento solo existe tras procesar `failed(n)`, **no puede existir un `failed` pendiente de un intento anterior mientras hay un intento vigente**; el `failed` de un intento anterior que se reentregue es no-op por la guarda `activeIntentId`/`activeAttempt`. No se necesita puerto de consulta Automation→Payments (se evita el ciclo de módulos y la ventana consulta/CAS). (4) A5 acepta `confirmed(n)` desde `AWAITING_PAYMENT` **o** `PAYMENT_FAILED` solo cuando `n == activeAttempt` (pago legítimo tardío del mismo intento, p. ej. `EXPIRED→RISK_PENDING` por `paidAt ≤ expires_at`): reserva si el horario sigue libre; si no, `booking.failed` + caso; el dinero nunca queda sin caso. Un pago de un intento anterior es `LATE` (ledger + caso), nunca `confirmed`. **F-01: A5 nunca descarta un `confirmed` en silencio:** todo `confirmed` que no pueda convertirse en `BOOKED` (estado excluido, intento distinto o hold no reservable) publica `appointment.booking.failed(motivo=REQUEST_NOT_BOOKABLE)` en la misma TX del inbox, y B12 abre un caso para todo intent `PAID` que en X min no tenga ni `BOOKED` ni `booking.failed`. La regla de adopción aplica también a `suspended`. **El barrido de `AWAITING_PAYMENT`** (Automation, sin consulta a Payments) usa el predicado único de I12; **`payment_event_adopted` pasa a TRUE en el mismo `UPDATE` de todo evento de pago que se aplica al intento activo (adopción, vínculo o coincidencia con el `intentId` fijado por el comando de reintento: `issued`, `suspended`, `confirmed`, `failed`); los no-op (intento anterior, `intentId` distinto) no la tocan (C-4)**; una solicitud con un evento de pago aplicado (`payment_event_adopted = TRUE`) nunca se barre y su dueño es B11/B12 en Payments; una solicitud en reintento cuyo comando se perdió (`payment_event_adopted = FALSE`) sí se barre al vencer `valid_until + M_barrido` y se notifica al paciente. (5) Cualquier estado terminal futuro de la solicitud (p. ej., cancelación durante el pago) queda **excluido** del CAS de A5. IT prueba: el reintento solo nace de `PAYMENT_FAILED` (con CAS y hold nuevo en la misma TX); un `failed(1)` reentregado tras iniciar el intento 2 es no-op; el orden `failed`-antes-que-`issued`; `confirmed(n)` tardío con la solicitud en `PAYMENT_FAILED` (reserva o `booking.failed` + caso); que un pago del intento anterior queda como `LATE`; el primer evento de un reintento coincide con el `intentId` fijado por el comando y el `confirmed(n+1)` reserva (N-20/C-4); y un comando de reintento rechazado por el índice de intent vivo devuelve la solicitud a `PAYMENT_FAILED` con el CAS correlacionado por `intentId` y `attemptNumber`, incluida la reentrega del rechazo y **el replay del comando original tras liberarse el índice** (la llave de idempotencia del comando lo deduplica; nunca crea un intent con el `intentId` ya rechazado) (N-21); el barrido de Automation (E10, predicado de I12) cubre `AWAITING_PAYMENT` vencido sin evento de pago aplicado. **IT-12 N-22…N-26 (casos explícitos):** (i) solicitud `AWAITING_PAYMENT` sin evento adoptado, barrida a `EXPIRED`; se reentrega `request.resolved` desde la DLQ: una sola fila `consumed_commands` `REJECTED_EXPIRED`, **cero filas en `payment_intents`**, **cero interacciones con `PeyClient`**, `failed(intentId = UUIDv5(eventId))` no-op por CAS y la solicitud sigue `EXPIRED`; (ii) igual con `payment.retry.requested` en una solicitud en reintento barrida (alcanzable porque el predicado es `payment_event_adopted = FALSE`): `REJECTED_EXPIRED`, `retry.rejected` no-op, sin intent ni cargo, y el replay del comando tras liberarse el índice no crea intent; (iii) **[en IT-12a, antes de Gate 1]** frontera: evento que pasa la comprobación temprana en `validUntil − ε` y llega a `renewHold` con `now ≥ expires_at` → `ISSUE_FAILED(HOLD_EXPIRED)` sin llamada a Pey (`expires_at == now` rechaza); (iv) el replay del mismo evento tras (iii) no crea un segundo intent ni un segundo efecto; (v) emisión iniciada antes de `validUntil` con los retardos máximos de la cadena: el barrido no expira la solicitud antes de `issued`/terminal; (vi) carrera de N hilos entre el barrido y la adopción de `issued`: gana exactamente uno; (vii) comando de reintento perdido (`dead`): el barrido expira tras `valid_until + M_barrido` y notifica al paciente; (viii) `issued` entregado después del barrido: no-op de estado, métrica `LATE_ISSUED_ON_TERMINAL_REQUEST` y, si luego llega el pago, `confirmed` → `booking.failed(REQUEST_NOT_BOOKABLE)` + caso; (ix) `renewHold` nunca acorta el hold; (x) reintento con `issued` aplicado y QR vigente más allá de `valid_until + M_barrido`: no se barre (C-4); (xi) el paciente elige una opción propuesta con anticipo obligatorio: no existe cita hasta `payment.codi.confirmed` y el hold elegido sigue el mismo predicado (C-3); además, elegir B tras proponer A→{B,C}, fallar el primer cobro y reintentar: el hold nuevo y la cita final son B (C-5); (xii) el `failed` de `REQUEST_EXPIRED` lleva `attemptNumber = 1` y lo adopta una solicitud en `AWAITING_PAYMENT` aún no barrida (N-27); (xiii) `payment.codi.suspended` del intento 1 con `activeAttempt = 0` y `activeIntentId = NULL`: se adopta, `payment_event_adopted = TRUE` y el barrido no libera su hold (N-28) |
| 2 | A5 `confirmed` → TX única (book + BOOKED + outbox) | CLINYA-80 | Dev-Payments | A1, A4; contrato de B9 | — | E8, §6.1; publica `booking.failed` ante cualquier fallo de booking tras `PAID` (no solo el CAS del hold) |
| 2 | K6–K8 DLQ, métricas, pruebas cruzadas | CLINYA-70/71/72 | Dev-Antifraude/Cash | K5 | — | IT-02/04/06 |
| 3 | IT10 E2E real + IT-12 (el resto; IT-12a ya corrió antes de Gate 1) + rotación de llave Pey y plan de rotación HMAC | CLINYA-81 | Todos | B9, B10, B11, B12, B14, A4, A5, K8 | — | autorización de despliegue |
| 3 | **B16** `raw_body`: tras el spike de B3 (qué datos trae el payload) se decide con Legal entre (a) no persistir el cuerpo bruto: se verifica la firma sobre los bytes recibidos y se persisten todos los campos firmados que usan B8/B9/B14 (webhook y transacción, charge, estado final, monto, moneda, cuenta/beneficiario, `paidAt`, timestamp firmado, resultado de validación y hash); requiere ampliar M3 y hacer `raw_body` nullable (hoy `NOT NULL`); B8/B9/B14 procesan desde esos campos normalizados; un evento firmado no parseable queda en revisión y nunca confirma automáticamente o (b) cifrado, acceso auditado, retención y purga con respaldos | (nueva) | Dev-Payments | B3, B7 | según opción | IT-08 con DEBUG |
| 3 | A6, A7, A8 | CLINYA-82/83/84 | Líder / Líder / Dev-Antifraude | B6 / A4 / A1 | M6, M7 | P1; pueden pasar al 28-dic. **Propuesta a decidir por el Líder:** A6 (estado/reintento por chatbot) puede diferirse si el piloto inicial opera con apoyo manual y el alcance lo dice; A3 no se difiere |

### Compuertas
- **Gate 1 (smoke controlado, IT11):** IT-12a (DST, E4, E5, E14 y el caso (iii) de N-23) verde; cuenta del equipo, monto acotado, sin pacientes, entorno y colas aislados (ver IT11).
- **Gate 2:** integración completa (cita, ticket, asiento, casos) en pruebas.
- **Gate 3 (IT10):** E2E real, IT-12 verde, llave de Pey rotada.
- **Gate-P (pacientes reales):** Gate 3 + B15 + B16 + dictamen legal de roles y flujo de fondos (§10) + **disposición contable aprobada y probada para cada transacción liquidada** (primaria, duplicada y tardía: ticket/asiento, cuenta transitoria o procedimiento manual documentado; un caso de revisión no sustituye la conciliación) + **decisión del Líder y tratamiento contable del anticipo en reprogramaciones (`replacesAppointmentId`; C-3/O-J)** + autorización 1.3 de despliegue.

### Calendario (estimación; supuesto: llave de Pey antes del lunes 14)
Fase 0: sáb 12 – lun 14-dic · Fase 1 (Gate 1): mar 15 – jue 17 · Fase 2 (Gate 2): jue 17 – lun 21 · Fase 3 (Gate 3): mar 22 – mié 23 · P1: 28-dic. **El tercer revisor estima fechas realistas distintas:** Gate 1 hacia el 18–21-dic y Gate 2 no antes de la primera semana de enero (la Fase 0 del Líder concentra M-unknown, A1, B5, B3-spike, B8 y B15; la Fase 3 choca con el 24–25-dic). Recortes propuestos sin perder garantías: B5 y B15 a Dev-Antifraude/Cash; los cambios de `ConversationService` y `PAYMENT_REQUIRED` del chatbot pasan de Gate 1 a Gate 2 (IT11 no usa pacientes); B16, rotación HMAC, historial de `payment_refunds`, medición del relay, A6, A7 y A8 entre Gate 3 y Gate-P. **Las fechas definitivas las decide el Líder con estimaciones por tarea;** Gate-P sigue sin fecha comprometida. Las fechas son provisionales hasta que cada responsable estime persona-días por tarea (la ventana de 2–3 días de la Fase 0 para el Líder no es creíble sin esa estimación). Costo adicional sobre v3 ≈ 3.5 días-persona tras retirar M-agenda.

### Autorizaciones 1.3 (una por paquete; el despliegue y el cobro real tienen la suya)
(1) M-unknown + A1 + M5 + B5 + B8; (2) B15 (módulo compartido); (3) B2 + B3 (dependencia WireMock); (4) B6 + B6b + B9 + B12 (productores de los eventos nuevos `issued`, `failed`, `suspended`, `confirmed` y consumidor del comando `payment.retry.requested`, que emite `payment.retry.rejected`); (5) B14 + M-casos + B10 + M4 + B11 + B12 + A3 + A4 + A5 (consumidores de los eventos del paquete (4), el comando `payment.retry.requested` que emite Automation, el evento `appointment.booking.failed` y el puerto hacia Agenda); (6) A6 + A7; (7) A8 (costo externo OpenRouter); (8) B16; (9) cada despliegue/cobro real.

## 9. Seguridad (modelo de amenazas)

| Amenaza | Control | Verificar |
|---|---|---|
| Webhook falsificado o con replay | firma Standard Webhooks, tolerancia de timestamp, `webhook_id` único, verificación de firma sobre los bytes recibidos y, según la decisión de B16, cuerpo crudo guardado antes de parsear o campos firmados normalizados | tolerancia, comparación en tiempo constante, límite de tamaño |
| Webhook firmado válido pero de otra transacción, cuenta o moneda | además del monto exacto: `chargeId` = intent, estado liquidado, `MXN`, cuenta/beneficiario de la clínica; si el webhook no trae un dato firmado, consultarlo a Pey (`getCharge`) con la credencial de esa clínica; nunca confirmar solo por monto | B3 (campos reales), B8, B9 |
| Pago hecho antes de expirar pero procesado después | elegibilidad por `paidAt`, gracia en expiración (E3) | IT-12 |
| Fuga de la llave de Pey | secreto solo en el entorno de Payments, ArchUnit, rotación tras Gate 3, nunca en Jira/Confluence/repo | cifrado en reposo si se persiste |
| Reidentificación por `patient_hmac` | dato seudonimizado; llave HMAC versionada (`patient_hmac_kid`), rotación con doble cómputo durante la ventana antifraude (24 h) y retiro posterior; las conteos no se reinician | IT-08 |
| Acceso indebido a casos (IDOR) | todo endpoint filtra por `clinic_id` del token y rol administrador; bitácora de cada transición de caso | pruebas de otro tenant |
| Inyección vía chatbot | el LLM no ve ni aporta montos; `estado_del_pago`/`reintentar_pago` leen estado o piden reemisión validada | A6 |
| SSRF/DoS en `PeyClient` | URL base fija, timeouts, reintentos acotados, sin reintento ciego de cobros | B3 |
| DoS en el endpoint del webhook | límite de tamaño, rate limit en el borde, guardar y salir | B7 |
| PII en logs, eventos y bandeja | sin payload a ningún nivel de log (B15); eventos sin `patientId`; `raw_body`: cifrado, acceso auditado, retención y purga con respaldos (B16) | IT-08 con DEBUG |
| Pérdida de eventos en el broker | publisher confirms, `mandatory`/returns, DLQ y replay seguro | B15, K6, IT-05 |
| Antifraude caído (fail-closed) | alerta in-app (≥3 `ANTIFRAUD_UNAVAILABLE` en 10 min), liveness/readiness separados | IT-06 |
| Cola o DLQ declaradas distinto en Java y Python | Java declara, Python en modo pasivo | K5/K6 |
| Reloj y zonas horarias | I11 | prueba con zonas distintas |

## 10. Cumplimiento normativo (mapa orientativo de controles — NO es declaración de cumplimiento ni de certificación; requiere dictamen legal/compliance)

### 10.1 Preguntas que condicionan el diseño (resolver antes de Gate-P)
| Id | Pregunta | Quién |
|---|---|---|
| Q-L1 | ¿Qué entidad legal es Pey, qué autorización tiene (p. ej. institución de fondos de pago electrónico, participante del SPEI/CoDi, o solo pasarela) y qué función contractual cumple? ¿Quién contrata, cobra y recibe cada pago y existe intermediación de fondos de terceros? | Legal/compliance con contrato y flujo de fondos |
| Q-L2 | ¿Qué obligaciones de la Ley Fintech y su regulación secundaria (continuidad, notificación de incidentes, nube de terceros) recaen sobre cada parte? | Legal |
| Q-L3 | Límite por mensaje de cobro CoDi (se identificó Circular 2/2025: 6,000 UDIs; **vigencia no verificada**), si aplica igual a push/QR, y reglas de junio de 2026 (contenido no verificado). `quoteDeposit` valida contra un límite configurable y define alternativa al excederlo | Legal + Pey |
| Q-L4 | Vigencia máxima del mensaje/QR y su relación con `expires_at` y el hold | Pey (contrato/documentación) |
| Q-L5 | LFPDPPP vigente: clasificación de `patientId`, `patient_hmac`, transacciones y citas; aviso de privacidad; encargados y transferencias (Pey, antifraude, OpenRouter); retención y supresión de `raw_body` y del ledger frente a obligaciones contables | Legal |
| Q-L6 | CFDI del anticipo, momento de emisión, aplicación/cancelación y plazos de conservación | Fiscal/contable |
| Q-L7 | Tratamiento contable de duplicados, tardíos y devoluciones (cuenta transitoria) y de la reclasificación del anticipo al prestar el servicio | Contabilidad |
| Q-L8 | LFPIORPI/PLD: sujetos obligados y umbrales por entidad y flujo (no inferir del monto) | Legal |
| Q-L9 | PCI DSS: confirmar con inventario del flujo que ninguna pantalla ni integración procesa datos de tarjeta | Seguridad + Pey |
| Q-P2 | ¿El secreto de firma del webhook es por cuenta/clínica o global? (hoy hay un único `PEY_WEBHOOK_SECRET`) | Pey (B3-spike) |
| Q-P1 | ¿Pey soporta idempotency key, durante qué ventana y con qué respuesta? ¿Permite consultar un cobro por referencia comercial? Si no, `UNKNOWN` se resuelve solo manualmente | Pey (B3 spike) |

### 10.2 Referencias identificadas (verificar vigencia en DOF/Banxico/CNBV antes de citarlas como fundamento)
CoDi/SPEI: Circulares 13/2017 y 14/2017 de Banxico y sus modificaciones. Ley para Regular las Instituciones de Tecnología Financiera y regulación secundaria (Circular 12/2018 de Banxico para IFPE; disposiciones de Banxico y CNBV): su aplicabilidad a cada parte (incluida Clinerya) es una hipótesis que el dictamen legal debe resolver (I7). LFPDPPP nueva, en vigor desde el 21-mar-2025 (el estado de salud es dato sensible).

### 10.3 Mapa de estándares (controles recomendados salvo que contrato, ley o certificación los exijan: **naturaleza por determinar**)
| Estándar | Control concreto en el plan | Evidencia | Naturaleza |
|---|---|---|---|
| ISO/IEC 27001 y 27002 (edición por confirmar) | control de acceso y multi-tenant, registro y auditoría, gestión de llaves, desarrollo seguro, incidentes, continuidad | §9, bitácora de casos, B15, B16, IT-08 | por determinar |
| ISO/IEC 27701 | minimización, finalidades, encargados | Q-L5, `patient_hmac_kid` | por determinar |
| ISO/IEC 27035 | respuesta a incidentes de pago/fraude | procedimiento en `docs/antifraude.md` | recomendada |
| ISO 22301 | continuidad: Pey, antifraude, broker; DLQ y replay | K6, B12, IT-05/06 | por determinar |
| ISO 31000 | gestión de riesgos documentada | §12 | recomendada |
| ISO 4217 / ISO 8601 (formatos, no cumplimiento) | código de moneda `MXN`; fechas con zona explícita; el almacenamiento en centavos es decisión propia (I1) | I1, I11 | técnica |
| ISO 20022 | solo si el esquema real de Pey/SPEI lo usa; citar la especificación aplicable | contratos de `PeyClient` | por confirmar |

## 11. Pruebas (TDD: ROJO primero, luego VERDE)

Unitarias por tarea; `*IT` JDBC con PostgreSQL real para índices y CAS; contratos cruzados Java↔Python (IT-01); PRE_QR por HTTP (IT-02); emisión contra Pey simulado y 1 centavo real (IT-03); POST_WEBHOOK por RabbitMQ real (IT-04); DLQ/replay sin duplicar (IT-05); caída del antifraude (IT-06); cadena de dinero con póliza y devolución (IT-07); seguridad y privacidad con DEBUG activo (IT-08); migraciones en base vacía y con datos (IT-09); E2E real (IT-10); cobro controlado (IT-11); **concurrencia y mensajería (IT-12)**; pruebas de límite CoDi y de retención; **pruebas añadidas por el tercer revisor:** publicar cada routing key existente (R-01); que `CANCELLED`/`UNKNOWN` no habiliten un segundo cobro (R-02, R-05); pago tardío con otro intent vivo (R-03); webhook en `ISSUING`/`UNKNOWN` e intents huérfanos (R-04); pago en TTL−1 con retraso del broker (R-09); y una prueba de integración de que el LLM no recibe ni aporta montos (criterio 1).

## 12. Riesgos abiertos

| Riesgo | Mitigación |
|---|---|
| Llave y cuenta CoDi de Pey no disponibles | B3/B6 con WireMock; smoke cuando se active la llave |
| Contrato antifraude (K0) sin firmar | firma hoy; incluye `patient_hmac_kid` antes de firmar |
| Pey sin sandbox, sin cancelación y sin devolución por API (hipótesis hasta el B3-spike) | montos acotados, llave rotada, reembolso manual documentado |
| Dictamen legal tarda | Gate-P depende de él; el resto avanza |
| Un solo desarrollador de Payments en la ruta crítica | PR pequeños, revisión cruzada |
| Cambio en módulo compartido (`messaging`) | B15 aislada, autorización 1.3 y documento 1.5 |

## 13. Preguntas para los revisores (ronda 3)
1. ¿Las respuestas de §14 (ronda 2) cierran N-01…N-09 y los tres PARCIAL (IDE-02, ALG-04, ALG-05)?
2. ¿Retirar M-agenda es seguro con A5 en una sola TX local? ¿Qué caso no cubre?
3. ¿`CLOSED` + el índice de intent vivo (todo salvo `ISSUE_FAILED`/`CLOSED`) impide reintentos incorrectos sin bloquear los legítimos? ¿Falta una transición hacia `CLOSED`?
4. ¿El orden de bloqueos de §6.1 es consistente con el código real (`OnlineBookingService`, `TransactionalAppointmentRequestUseCase`)? ¿Queda algún ciclo?
5. ¿Gate 1 aislado y Gate-P (con disposición contable por transacción) son las compuertas correctas?
6. ¿Algo del recorte (un solo cobro real, B9 sin ledger en Gate 1, B16 con opción de no persistir el cuerpo) rebaja una garantía obligatoria?

## 14. Registro de decisiones — ronda 1 (Luna 6 → Claude)

**Los registros §14.x son históricos: ante cualquier contradicción prevalecen §2–§8.**

Verificación independiente de Claude: ALG-04, SEG-02, SEG-01, ALG-05, CON-01 y ALG-02 confirmados contra el código.

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| DEP-01 | ALTA | ACEPTADO | M-unknown en Fase 0; B6 depende de ella (§5, §8) |
| CON-01 | ALTA | ACEPTADO | E13; A1 incluye bloqueo y CAS en mutaciones del hold (§6, §8) |
| CON-02 | ALTA | ACEPTADO | E8; A5 en una TX; M-agenda `appointment_id` (§5, §6) |
| ALG-01 | ALTA | ACEPTADO con matiz | `paidAt` (webhook o `getCharge`), gracia de 120 s, `EXPIRED→RISK_PENDING` (§4, E3) |
| IDE-01 | ALTA | ACEPTADO | `source_event_id` único; reintento legítimo = comando propio (§4, §5) |
| IDE-02 | ALTA | ACEPTADO parcial | ledger inmutable + caso único por transacción (M-casos). El tratamiento contable de duplicados/tardíos queda como decisión de Contabilidad (Q-L7, Gate-P): no se crea ticket ni asiento para el duplicado hasta decidirlo |
| ALG-02 | ALTA | ACEPTADO | B10 emite `fullyPaid=false`; Accounting ya usa `ANTICIPOS_PACIENTES` (D-9) |
| ALG-03 | ALTA | ACEPTADO | la renovación la hace B6 antes de Pey, con `qr_ttl` y margen; el QR no se expone sin renovación (§3, D-2) |
| DEP-02 | ALTA | ACEPTADO parcial | se conserva el cobro real de v3-D8 pero como **smoke controlado** (Gate 1); pacientes reales solo en Gate-P (D-10). **Decisión que ratifica el Líder** |
| SEG-01 | ALTA | ACEPTADO | §9 y §4: `chargeId`, `MXN`, cuenta, estado liquidado; `getCharge` en B3 |
| ALG-04 | ALTA | ACEPTADO parcial | publisher confirms + returns + sin payload en logs (B15) antes del smoke. **Diferido:** *lease* por agregado y relay multi-instancia (relay único en MVP; consumidores sin supuesto de orden; E14/IT-12). Condición: reabrir si se despliega más de una instancia |
| CUM-01 | ALTA | ACEPTADO | I7 es hipótesis; §10.1 Q-L1/Q-L2; Gate-P exige dictamen |
| SEG-02 | ALTA | ACEPTADO | I9, B15, B16 (§8, §9) |
| EST-01 | MEDIA | ACEPTADO | fila `ISSUING→ISSUE_FAILED` (§4) |
| ALG-05 | MEDIA | ACEPTADO | I11 reescrita |
| SEG-03 | MEDIA | ACEPTADO | `patient_hmac_kid` en M-unknown y contrato K0; rotación en §9 |
| DEP-03 | MEDIA | ACEPTADO | §1.1 con las reglas 1.1–1.8 leídas de Confluence |
| CUM-02 | MEDIA | ACEPTADO | §10.3 con columna de naturaleza y sin declaración de cumplimiento |

## 14.1 Registro de decisiones — ronda 2 (Luna 6 → Claude)

Verificado por Claude: `TransactionalAppointmentRequestUseCase` envuelve Agenda, solicitud y outbox en una TX (`@Transactional` por operación); el adaptador `SlotBookingAdapter` entra al servicio de Agenda dentro de esa TX.

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| IDE-02 (PARCIAL) | ALTA | ACEPTADO | Gate-P exige disposición contable por transacción (§8) |
| ALG-04 (PARCIAL) | ALTA | ACEPTADO | B15 con confirm síncrono correlacionado, lote pequeño, relay único (§8, E14) |
| ALG-05 (PARCIAL) | MEDIA | RECHAZADO parcialmente, con alternativa | no se migra `expires_at` del hold en el MVP (TTL de minutos, columna de Agenda); una sola función de conversión y prueba con zonas distintas; migrar a `TIMESTAMPTZ` solo si la prueba falla (I11) |
| N-01 | ALTA | ACEPTADO | §6.1 orden de bloqueos y TX cortas |
| N-02 | ALTA | ACEPTADO | B9 usa columnas de `payment_intents` en Gate 1; M-casos antes de B14 (§5, §8) |
| N-03 | ALTA | ACEPTADO con variante | estado terminal `CLOSED` y índice de intent vivo que bloquea `EXPIRED`/`CANCELLED`/`REVIEW_REQUIRED` hasta comprobar con `getCharge` (§4, §5) |
| N-04 | ALTA | ACEPTADO | Gate-P exige disposición contable de cada transacción (§8); la decisión contable sigue siendo de Contabilidad (Q-L7) |
| N-05 | ALTA | ACEPTADO | E14, B15, IT-12 con nack, return, timeout y rollback |
| N-06 | MEDIA | ACEPTADO | IT11 con entorno y colas aislados (§8) |
| N-07 | MEDIA | ACEPTADO | gracia configurable, `getCharge` antes de cerrar, elegibilidad solo por `paidAt` (§4) |
| N-08 | MEDIA | ACEPTADO | ledger append-only; `payment_refunds` aparte (§5) |
| N-09 | MEDIA | ACEPTADO | dependencias de A5, B10, B12, B14 e IT-12 con E6 (§6, §8) |
| D2.1 M-agenda | — | ACEPTADO | M-agenda retirada; condición de reapertura en E8 |
| D2.5 B16 | — | ACEPTADO como opción | decisión (a) no persistir el cuerpo o (b) cifrar y purgar, tras el spike de B3 (§8) |
| D2.6 un solo cobro real | — | ACEPTADO | B3 sin cobro real; solo IT11 |
| D1 A6 diferible | — | PROPUESTA | decisión del Líder (§8); A3 no se difiere |
| D4 segunda renovación del hold | — | ACEPTADO | se elimina: si Pey excede el hold renovado, `ISSUE_FAILED` (§3, D-2) **[sustituido por R-02, §14.4: `CANCELLED`]** |

## 14.2 Registro de decisiones — ronda 3 (Luna 6 → Claude)

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| ALG-05 | MEDIA | ACEPTADO | prueba DST bloqueante antes de Gate 1; migrar a `TIMESTAMPTZ` si falla (I11) |
| N-03 | ALTA | ACEPTADO | `EXPIRED/CANCELLED→REVIEW_REQUIRED` si no hay `getCharge`; `CLOSED` solo con evidencia de no liquidación y QR no cobrable (§4) |
| N-10 | ALTA | ACEPTADO | handler `@Transactional` único con inbox + Agenda + solicitud + outbox; ACK tras commit; IT-12 (§6 E8) |
| N-11 | MEDIA | ACEPTADO | backfill idempotente desde M2 + reproceso de M3 (§5) |
| N-12 | ALTA | ACEPTADO | `batch-size=1`, timeout de confirm 3 s (§6 E14, B15) |
| N-13 | MEDIA | ACEPTADO | campos normalizados mínimos si B16 elige no persistir el cuerpo (§8) |
| N-14 | MEDIA | ACEPTADO | campos de `payment_refunds` y verificación de lo acumulado (§5) |
| D (8 recortes) | — | ACEPTADOS | ya reflejados; A6/A7/A8 diferibles según decisión del Líder |

## 14.3 Registro de decisiones — ronda 4 (Luna 6 → Claude)

| Hallazgo | Decisión | Dónde quedó |
|---|---|---|
| N-03 (definición de `CLOSED`) | ACEPTADO | §4: `CLOSED` solo con evidencia de no liquidación y QR no cobrable |
| ALG-05 / hallazgo ALTA (DST después de Gate 1) | ACEPTADO | IT-12a desdoblada, prerrequisito de Gate 1 (I11, §8) |
| N-13 | ACEPTADO | B16: procesar desde campos normalizados |
| Riesgo residual aceptado | REGISTRADO | relay único sin lease; reabrir si se despliega más de un relay |

## 14.4 Registro de decisiones — revisión del tercer agente Claude (R-01…R-15)

Verificado por Claude en el código: `appointment.confirmed` no está enlazada a ninguna cola y no existe `mandatory` ni exchange alterno (R-01); `AppointmentRequestResolvedEvent` no trae `holdId`/`doctorStaffId`/`patientId` (R-07); `cash_payment_lines.method` no admite `CODI` y `cash_tickets` exige `created_by_staff_id`, `patient_id` y `cash_session_id` (R-08).

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| R-01 | CRÍTICA | ACEPTADO (con variante: alternate-exchange por política, no por redeclaración) | E14, B15, IT-12a |
| R-02 | CRÍTICA | ACEPTADO | §4 (`ISSUE_FAILED` solo si está probado que no hay cargo; `CANCELLED`), D-2 |
| R-03 | ALTA | ACEPTADO | §4: pago sobre `ISSUE_FAILED`/`CLOSED` → ledger `LATE` + caso, sin cambio de estado |
| R-04 | ALTA | ACEPTADO | §4: transiciones desde `ISSUING`/`UNKNOWN`, huérfanos, `RISK_PENDING` sin respuesta, override D5 |
| R-05 | ALTA | ACEPTADO | §4: «no existe» concluyente solo con garantía de idempotencia o ventana |
| R-06 | ALTA | ACEPTADO | `payment.codi.failed`, `PAYMENT_FAILED`, barrido de `AWAITING_PAYMENT` (A4, E10); autorización 1.3 por evento nuevo |
| R-07 | ALTA | ACEPTADO | A1 amplía el contrato de `request.resolved`; puertos de lectura |
| R-08 | ALTA | ACEPTADO | M4 completa |
| R-09 | ALTA | ACEPTADO | `bookPaidHold` bajo bloqueo del médico (E8) |
| R-10 | MEDIA | ACEPTADO | I11: TZ del despliegue fijada |
| R-11 | MEDIA | ACEPTADO | B3-spike en Fase 0; IT-12a/IT-12b; M3 ampliada por B16 (a) |
| R-12 | MEDIA | ACEPTADO | barrido con TX por solicitud (E10) |
| R-13 | MEDIA | ACEPTADO | guarda de expiración incluye `FAILED` y `UNPARSEABLE` |
| R-14 | MEDIA | ACEPTADO | `batch-size=1` en bucle con tope; medir en IT-12a |
| R-15 | BAJA | ACEPTADO | textos corregidos; Q-P2 añadida |
| Sobreingeniería: UUID v5 en E7 | — | ACEPTADO | eliminado (el outbox va en la TX del ticket) |
| Sobreingeniería: `payment_refunds` con historial y rotación HMAC | — | YA EN Gate-P | sin cambio |

## 14.5 Registro de decisiones — ronda 5 (Luna 6 → Claude)

Verificado por Luna en el código: `RabbitTopologyConfig` declara el exchange sin argumentos; el relay borra la fila al publicar; `SlotHold.Status` no tiene `EXPIRED`; `AppointmentService` rechaza citas pasadas; `ConversationService` confirma al recibir `BOOKED`.

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| R-01 (parcial) | CRÍTICA | ACEPTADO; se elige **una** vía (bindings explícitos, no alternate-exchange) | E14, B15: N fallos → `dead` y continuar; `break` solo ante indisponibilidad global; buzón con alerta y replay |
| R-07 (parcial) | ALTA | ACEPTADO; el evento **no** lleva `patientId` (se retira de A1) | A1: outcome `PAYMENT_REQUIRED`, puerto de lectura, compatibilidad de mensajes antiguos |
| R-08 (parcial) | ALTA | ACEPTADO | M4: enum, DTO, entidad, mapper, puerto de sistema |
| R-09 (parcial) | ALTA | ACEPTADO | `bookPaidHold` solo con inicio futuro; sin `EXPIRED` persistido hoy |
| R-14 (parcial) | MEDIA | ACEPTADO con valores provisionales | tope 20; criterio p95 < 5 s medido en Gate 2 |
| N-16 | ALTA | ACEPTADO | `ISSUING` no pasa a `CANCELLED` con Pey sin responder; pago sobre `CANCELLED` → ledger + `LATE_CANCELLED` |
| N-17 | ALTA | ACEPTADO | `booking.failed` ante cualquier fallo de booking tras `PAID` (D-3, A5) |
| Contradicciones B | MEDIA | ACEPTADAS | `UNKNOWN→REVIEW_REQUIRED` explícito; E8 vs D-3; buzón con retención |
| Optimización D.1–D.6 | — | ACEPTADAS | una sola vía de rutas sin consumidor; medición de rendimiento en Gate 2; B16 tras el spike y antes de Gate-P; rotación HMAC justo antes de Gate-P; §14.x puede condensarse al cerrar |

## 14.6 Registro de decisiones — ronda 6 (Luna 6 → Claude)

Verificado por Luna: el esquema del outbox ya tiene `dead_at` y `JdbcOutboxStore.markDead` existe (R-01 no requiere migración); `DomainEventRoutingKeys` contiene también dos constantes de exchange que la prueba de bindings debe excluir.

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| R-01, R-08, R-09, R-14, N-16 | — | RESUELTOS por Luna | sin cambio; IT-12a itera solo constantes de routing key (no de exchange) |
| Decisión mía: bindings explícitos | — | CONFIRMADA por Luna | E14; el buzón es temporal: replay antes del vencimiento o del límite |
| Decisión mía: sin `patientId` en el evento | — | CONFIRMADA por Luna | A1 |
| R-07 (parcial) | ALTA | ACEPTADO | A1: el puerto de Automation devuelve `patientId` y teléfono |
| N-17 y N-19 | ALTA | ACEPTADOS (mismo problema) | E8: fallo de negocio como resultado con savepoint o validación previa; commit de inbox + CAS + `booking.failed`; solo los técnicos revierten; nuevo estado `PAYMENT_BOOKING_FAILED` en Automation |
| N-18 | ALTA | ACEPTADO | A4/A5: guarda `activeIntentId = event.intentId` |
| Riesgo residual | — | REGISTRADO | `domain.unconsumed` es temporal: alerta y replay a tiempo |

## 14.7 Registro de decisiones — ronda 7 (Luna 6 → Claude)

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| R-07, N-17, N-19 | — | RESUELTOS por Luna | sin cambio |
| Contradicciones B | — | SIN CONTRADICCIONES | `PAYMENT_BOOKING_FAILED` fuera del barrido de E10; savepoint compatible con §6.1 si se limita al intento de reserva |
| N-18 | ALTA | ACEPTADO, con refinamiento propio a confirmar | A4/A5: `activeIntentId` + `activeAttempt` monotónico; `intentId` y `attemptNumber` en todos los eventos de pago; adopción por CAS del intento mayor |
| Riesgo residual | — | REGISTRADO por Luna | `domain.unconsumed` temporal; alerta y replay oportunos |
| Validaciones pendientes | — | REGISTRADAS | Legal (Q-L1, Q-L2, Q-L5, Q-L8), Contabilidad (CFDI, duplicados, tardíos, devoluciones, reclasificación), Pey (límites, QR, campos firmados, idempotencia, `getCharge`, secreto), Seguridad (PCI, clasificación de datos, `raw_body`, DEBUG) |

## 14.8 Registro de decisiones — ronda 8 (Luna 6 → Claude)

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| N-18 (parcial): `failed(1)` tardío con `issued(2)` emitido pero no entregado | ALTA | ACEPTADO | A4: los eventos son pistas; la acción irreversible se confirma con el puerto de solo lectura `currentAttempt(requestId)` de Payments **[sustituido en la ronda 9, §14.9: ese puerto se eliminó]**; A5 acepta `confirmed(n)` desde `PAYMENT_FAILED` si `n ≥ activeAttempt` |
| Pago del intento anterior tras `ISSUE_FAILED`/`CLOSED` | — | CONFIRMADO | `LATE` + caso, nunca `confirmed` (§4) |
| Sin hallazgos nuevos | — | — | — |

## 14.9 Registro de decisiones — ronda 9 (Luna 6 → Claude)

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| N-18: carrera entre `currentAttempt` y la liberación del hold | ALTA | ACEPTADO; se **sustituye** el puerto de consulta por un protocolo sin carrera | A4/A5: Payments crea reintentos solo por el comando `payment.retry.requested` de Automation, emitido desde `PAYMENT_FAILED` en la misma TX que el CAS, con hold nuevo; `confirmed(n)` desde `PAYMENT_FAILED` solo si `n == activeAttempt` |
| Dependencia Automation→Payments (1.5) | — | ELIMINADA | no hay puerto de consulta; nuevo contrato = comando de reintento (autorización 1.3 del paquete A4/A6) |
| A5 y estados terminales | — | ACEPTADO | el CAS de A5 solo acepta `AWAITING_PAYMENT`/`PAYMENT_FAILED`; todo terminal futuro queda excluido |

## 14.10 Registro de decisiones — ronda 10 (Luna 6 → Claude)

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| N-18 | ALTA | RESUELTO por Luna (sin ruta autónoma de Payments; sin dependencia Automation→Payments; hold nuevo compatible con §6.1 si se respeta el orden) | A4/A5 |
| N-20 | ALTA | ACEPTADO | adopción con igual número y `activeIntentId IS NULL`; el comando de reintento lleva el `intentId` generado por Automation |
| N-21 | ALTA | ACEPTADO | `failed` solo en `ISSUE_FAILED`/`CLOSED`; `payment.codi.suspended` para `UNKNOWN`/`EXPIRED`/`CANCELLED`/`REVIEW_REQUIRED`; `payment.retry.rejected` ante el índice de intent vivo |
| Eventos nuevos | — | REGISTRADOS | cinco eventos nuevos: `payment.codi.failed`, `payment.codi.suspended`, `payment.retry.requested`, `payment.retry.rejected` y `appointment.booking.failed`: autorización 1.3 del paquete (5); el reintento automático (A6) tiene su propio paquete (6) |

## 14.11 Registro de decisiones — ronda 11 (Luna 6 → Claude)

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| N-20 | ALTA | RESUELTO por Luna (sin conflicto de esquema entre `id` impuesto, `attempt_number` y `source_event_id`; migración `V20261209_2100`) | A4 |
| `suspended`→`CLOSED`/`ISSUE_FAILED`, reentrega de `rejected` por I6, barrido sin dueño | — | CONFIRMADOS coherentes por Luna | A4 |
| N-21 (CAS de `retry.rejected`) | ALTA | ACEPTADO | `payment.retry.rejected` lleva `intentId` propuesto y `attemptNumber`; CAS `AWAITING_PAYMENT ∧ active_intent_id = event.intentId ∧ active_attempt = event.attemptNumber`; el intent rechazado nunca se crea |

## 14.12 Cierre con Luna 6 (ronda 12)

`VEREDICTO: ACUERDO`. N-21 resuelto bajo I6; sin hallazgos nuevos CRÍTICA/ALTA. Nota registral de Luna atendida (§14.10 enumera ahora los cinco eventos). Según Luna: el paquete 1.3 (5) —B14, M-casos, B10–B12, A3–A5 y sus eventos— está listo para autorización e implementación; el reintento automático de A6 tiene autorización aparte y puede diferirse a operación manual; la integración depende de validar con Pey idempotencia, consulta y datos firmados; el cobro a pacientes reales depende además del dictamen legal, la disposición contable probada y la autorización de despliegue.

**Riesgos residuales aceptados:** relay único sin lease (reabrir si se despliega más de un relay); `domain.unconsumed` es un buzón temporal (alerta y replay a tiempo); si Pey no ofrece consulta concluyente, `UNKNOWN`/`CANCELLED`/`REVIEW_REQUIRED` pueden bloquear reintentos indefinidamente (fail-closed intencional).

## 14.13 Registro de decisiones — pasada final del tercer agente Claude sobre v4.12 (F-01…F-11)

Verificado por Claude en el código: no existe ninguna tabla de inbox de consumidores (solo `payments.pey_webhook_inbox` y `billing.stripe_applied_invoices`; Accounting deduplica por `source_event_id`) — F-02; `bookHeldSlot` convierte `IllegalArgumentException`/`IllegalStateException` en `SlotUnavailableException` y restaura el hold (`OnlineBookingService.java:132-134`) — F-07.

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| F-01 | ALTA | ACEPTADO | A5 nunca descarta un `confirmed` en silencio (`booking.failed` con `REQUEST_NOT_BOOKABLE`); adopción también por `suspended`; barrido con `active_intent_id IS NULL` y antigüedad mínima **[sustituido por I12, §14.16]**; B12 abre caso para `PAID` sin `BOOKED`/`booking.failed` |
| F-02 | ALTA | ACEPTADO | `payments.consumed_commands` (M-unknown) y `automation.consumed_events` (M5) |
| F-03 | ALTA | ACEPTADO | B6b; productores/consumidores explícitos; `PRE_QR BLOCK` emite `failed`; reintento manual = acción administrativa de A4; `PAYMENT_FAILED` vence por barrido; `PAYMENT_BOOKING_FAILED` terminal cerrado por B11. Reubicados en el paquete (4) en §8 |
| F-04 | MEDIA | ACEPTADO | §3 y §4 corregidos |
| F-05 | MEDIA | ACEPTADO | N de B12 con cota inferior; UUIDv5 para PRE_QR |
| F-06 | MEDIA | ACEPTADO | B9 sin caso formal en Gate 1; B12 depende de B11 |
| F-07 | MEDIA | ACEPTADO | `bookPaidHold` con resultado tipado y savepoint |
| F-08 | MEDIA | ACEPTADO | IT-12a verifica DLX y alerta |
| F-09 | MEDIA | ACEPTADO | `cash_bank_account_id` en M1; B14 ignora `DUPLICATE` de la misma transacción |
| F-10 | MEDIA | ACEPTADO como propuesta | calendario con fechas realistas y recortes; **decisión del Líder** |
| F-11 | BAJA | ACEPTADO | marcadas como hipótesis hasta el B3-spike |

## 14.14 Registro de decisiones — ronda 13 (Luna 6 → Claude)

Luna verificó la incorporación de F-01…F-11 como fiel; M-unknown y M5 siguen en Fase 0 y cada inbox es de su módulo (1.6); la reentrega ya aplicada es no-op por inbox y `booking.failed` corresponde solo al primer procesamiento (sin contradicción); F-10 queda como propuesta del Líder. Nota de secuencia aceptada: B12 se ejecuta detrás de B11 aunque aparezca en dos paquetes.

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| N-22: `request.resolved` tardío o en replay tras el barrido | ALTA | ACEPTADO | `validUntil` en `request.resolved` y en `payment.retry.requested`; B6/B6b rechazan si vencido (`REQUEST_EXPIRED`); el barrido exige `now > validUntil + margen` **[sustituido por I12, §14.16]**; IT-12 de replay posterior al barrido |

## 14.15 Registro de decisiones — ronda 14 (Luna 6 → Claude)

Luna cerró la ronda 13 en DESACUERDO (N-22) y la ronda 14 en DESACUERDO (N-23, N-24); informe en `docs/planes/discusion/ronda-14-luna.md`. Verificado por Claude en el código: `SlotHold.isActiveAt` trata como inactivo un hold con `expiresAt ≤ now`, pero la expiración no se persiste (el estado sigue `ACTIVE`), de modo que la barrera debe vivir en `renewHold`, que hoy no existe (`SlotHold.java:31-33`, `OnlineBookingService.java:123-127`).

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| N-23 | ALTA | ACEPTADO | I12: una sola cota `validUntil = expires_at` del hold, sin margen; barrera autoritativa `renewHold` (CAS desde `ACTIVE` con `expires_at > now`, E13); comprobación temprana en B6/B6b; un único margen `M_barrido` (ya no se suman dos márgenes) |
| N-24 | ALTA (matiz de Claude: la transición `ASSESSING→ISSUE_FAILED` ya existía; faltaba nombrar el disparador y decidir si se crea fila) | ACEPTADO | §4: filas nuevas para `request.resolved` vencido (intent insertado en `ISSUE_FAILED/REQUEST_EXPIRED`, sin PRE_QR ni Pey) **[sustituido por §14.16: sin fila en `payment_intents`]** y `payment.retry.requested` vencido (`consumed_commands` `REJECTED_EXPIRED` + `retry.rejected`) |
| IT-12 de N-22 sin aserciones | — | ACEPTADO | A4: casos (i)–(v) con aserciones explícitas |
| B3-spike como go/no-go | — | ACEPTADO (con el matiz de Luna) | §8: go/no-go para B6/B8; no bloquea M-unknown ni A1 |
| Legibilidad de A4/E8 y registros 14.x | — | PARCIAL | marcados como sustituidos §14.1 D4 y §14.8; la regla «prevalecen §2–§8» queda en §14. Extraer A4/E8 a una sección propia queda propuesto, sin cambiar el contenido |
| Calendario | — | REGISTRADO | decisión del Líder (F-10); sin cambio |

## 14.16 Registro de decisiones — ronda 15 (Luna 6 y segundo agente Claude → Claude principal)

Informes: `docs/planes/discusion/ronda-15-luna.md` (DESACUERDO: N-25, N-26) y `docs/planes/discusion/ronda-15-claude.md` (DESACUERDO: C-1, C-2). Ambos dan por bueno el diseño de fondo de I12 y de las filas de §4. Verificado por Claude principal en el código de `origin/integraciones-y-pruebas`: `SlotBookingPort.hold` devuelve `UUID` (`SlotBookingPort.java:13`) y el adaptador descarta `expiresAt` (`SlotBookingAdapter.java:31`); `releaseHoldsOf` solo libera `holdId` en `PENDING` (`AppointmentRequestService.java:258-264`); la tabla de solicitudes (V60) no tiene `valid_until`.

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| N-25 (Luna) + C-1 parte 3 | ALTA | ACEPTADO | `validUntil` del comando de reintento = `expires_at` del hold nuevo; `HoldInfo(holdId, expiresAt)` en `SlotBookingPort` (cambio de contrato, paquete (1)); columna `valid_until` en M5 (A1, A4, M5) |
| C-1 parte 1 (dos umbrales del barrido) | ALTA | ACEPTADO | frase de F-01 eliminada; predicado único en I12 y A4 |
| C-2 (barrido nunca toca un reintento; IT-12 (ii) inalcanzable; comando perdido) | ALTA | ACEPTADO | predicado `payment_event_adopted = FALSE` en lugar de `active_intent_id IS NULL`; columna en M5; IT (ii) alcanzable y casos (vi)–(vii) |
| N-26 (Luna) + O-1 | ALTA | ACEPTADO CON MATIZ | I12 deja de afirmar «no puede»: vale dentro de `T_entrega`; el residual (entrega fuera de la cota) degrada a F-01 con métrica `LATE_ISSUED_ON_TERMINAL_REQUEST`, alertas de DLQ y antigüedad del `issued` pendiente; casos IT (viii). No se añade un evento nuevo |
| O-3 (esquema NOT NULL, señales antifraude, fallo del puerto) | MEDIA | ACEPTADO CON CAMBIO DE DISEÑO | **el evento/comando vencido ya no crea fila en `payment_intents`**: solo `consumed_commands(REJECTED_EXPIRED)` y `failed` con `intentId = UUIDv5(eventId)`; evita columnas NOT NULL, la contaminación de `patientUnpaidIntents24h` y la dependencia del puerto de Automation. **Cambia lo aceptado en la ronda 15 por Luna: se somete a confirmación en la ronda 16** |
| Matiz sobre `failed` en solicitud no barrida | — | ACEPTADO | A4: la adopta y pasa a `PAYMENT_FAILED`; no-op solo tras el barrido; igual para `retry.rejected` |
| O-2 | MEDIA | ACEPTADO | caso (iii) pasa a IT-12a y Gate 1 lo lista |
| O-4 | MEDIA | ACEPTADO | E13: `expires_at = max(actual, solicitado)` |
| O-5 | MEDIA | ACEPTADO | A1/E10: el barrido libera `holdId` en `AWAITING_PAYMENT` |
| O-6 | BAJA | ACEPTADO | `M_barrido` cuenta N de B12 una sola vez |
| O-7 | MEDIA | ACEPTADO COMO PROPUESTA | A1 renueva el hold a `now + ventana_de_pago` (30 min inicial, configurable) al pasar a `AWAITING_PAYMENT`; **decisión nueva del Claude principal, a confirmar en la ronda 16** |
| B3-spike | — | ACEPTADO | B6 lista B3-spike en «Depende de». Pendiente: responsable y lista mínima de respuestas del spike (propuesta del segundo agente) |
| Gate 1 / IT-12a | BAJA | ACEPTADO | Gate 1 nombra el contenido de IT-12a |
| B6/B6b alineadas con I12 | BAJA | ACEPTADO | §8 filas B6 y B6b |

## 14.17 Registro de decisiones — ronda 16 (Luna 6 y segundo agente Claude → Claude principal)

Informes: `docs/planes/discusion/ronda-16-luna.md` (DESACUERDO: N-27) y `docs/planes/discusion/ronda-16-claude.md` (DESACUERDO: C-3, C-4). Ambos aceptan el cambio de diseño «sin fila en `payment_intents`» (condicionado a N-27/O-A…O-D) y O-7 (renovación del hold). Verificado por Claude principal: `AppointmentRequestService.chooseOption` llama a `booking.book(...)` sin política de anticipo (`AppointmentRequestService.java:100-116`; `ConversationService.java:368-377`; `ChooseProposalTool.java:59`).

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| N-27 (Luna) y O-B | ALTA | ACEPTADO | §4: el `failed` de `REQUEST_EXPIRED` lleva `attemptNumber = 1`; IT (xii) |
| C-4 | ALTA | ACEPTADO | M5, A4: `payment_event_adopted` pasa a TRUE con todo evento de pago **aplicado** (adopción, vínculo o coincidencia de `intentId`); regla N-20 acotada al primer intento; `activeAttempt` inicial = 0; IT (x) |
| C-3 (hueco de alcance previo: `OPTIONS_PROPOSED → chooseOption` agenda sin anticipo) | ALTA | ACEPTADO | A1: CAS `OPTIONS_PROPOSED→AWAITING_PAYMENT` con renovación, `request.resolved(PAYMENT_REQUIRED)` y tratamiento en `ConversationService`/`ChooseProposalTool`; E10; IT (xi). **Reprogramaciones (`replacesAppointmentId`): decisión pendiente del Líder**, fuera del alcance mientras tanto (sección 1) |
| O-A | MEDIA | ACEPTADO | excepción a N-21 en A4 |
| O-C, O-D | MEDIA | ACEPTADO | §4: dedupe (`consumed_commands`) antes que caducidad; `eventId` determinista del `failed` reemitido |
| O-E | MEDIA | ACEPTADO | `T_entrega` inicial = 120 s; alerta sobre outbox `payment.*` pendiente/`dead` y DLQ |
| O-F | BAJA | ACEPTADO | `M_barrido` como configuración compartida de `clinerya-app` |
| O-G | BAJA | ACEPTADO | `consumed_commands` con `request_id` y `reason` |
| O-H | BAJA | ACEPTADO | frase obsoleta de B12 corregida; §14.13, §14.14 y §14.15 marcados como sustituidos |
| O-I y semántica de `ventana_de_pago` | MEDIA | ACEPTADO | A1: piso por el `max`; TTL del hold del reintento = `ventana_de_pago`; validación `ventana_de_pago > M_barrido + N`; rechazo de `renewHold` = «la solicitud venció» |

## 14.18 Registro de decisiones — ronda 17 (Luna 6 y segundo agente Claude → Claude principal)

Informes: `docs/planes/discusion/ronda-17-luna.md` (DESACUERDO: N-28) y `docs/planes/discusion/ronda-17-claude.md` (DESACUERDO: C-5). Ambos dan por cerrados N-27 y C-4 y por cubierto C-3 en lo esencial; la exclusión de reprogramaciones se acepta como decisión de alcance explícita. Verificado por Claude principal: `AppointmentRequest.copy` conserva siempre `start`/`end` (`AppointmentRequest.java`, `booked`, `optionsProposed`, `expired`).

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| N-28 (Luna) | ALTA | ACEPTADO | A4: `suspended` y `failed` llevan `attemptNumber`; `suspended` entra en la regla de adopción; IT (xiii) |
| C-5 | ALTA | ACEPTADO | A1 (C-3): la TX de `chooseOption` actualiza `hold_id`, `start` y `end`; orden: renovar la elegida, luego liberar las demás y limpiar `proposedOptions`; el `holdSlot` del reintento usa el `start`/`end` vigentes; IT (xi) ampliado |
| O-J | MEDIA | ACEPTADO | Gate-P exige la decisión del Líder y el tratamiento contable del anticipo en reprogramaciones |
| O-K | BAJA | ACEPTADO | frase de IT de A4 corregida («coincide con el `intentId` fijado por el comando») |
| O-L | BAJA | ACEPTADO | §6.1 punto 6: orden por `id` del hold dentro del bloqueo por médico |

## 14.19 Registro de decisiones — ronda 18 (Luna 6 y segundo agente Claude → Claude principal)

Informes: `docs/planes/discusion/ronda-18-luna.md` (DESACUERDO: N-29) y `docs/planes/discusion/ronda-18-claude.md` (**ACUERDO**, sin hallazgos CRÍTICA/ALTA). Ambos dan por cerrados N-28 y C-5.

| Hallazgo | Sev. | Decisión | Dónde quedó |
|---|---|---|---|
| N-29 (Luna) y O-P | ALTA según Luna (precisión de alcance; coincide con la observación O-P del segundo agente) | ACEPTADO | §1.2 criterio 3: aplica a las citas del chatbot cuya política exige anticipo; las rutas sin anticipo (política sin anticipo; reprogramaciones mientras el Líder no decida) siguen el flujo normal |
| Título de A4 sin `suspended` (Luna) | BAJA | ACEPTADO | §8, fila A4 |
| O-M | BAJA | ACEPTADO | A4: el CAS de reintento actualiza `hold_id` al hold nuevo; A1: la función de decisión del anticipo devuelve «sin anticipo» si `replacesAppointmentId != null` |
| O-N | BAJA | ACEPTADO | A4: si el horario ya no está disponible, la solicitud permanece en `PAYMENT_FAILED` y se avisa al paciente (ya no hay flujo de opciones) |
| O-O | BAJA | ACEPTADO | A1: opción elegida vencida → las opciones se descartan hasta `declineOptions` |

## 14.20 Cierre trilateral (rondas 14 a 19)

**Resultado:** en la ronda 19, Luna 6 (`gpt-6-luna`, esfuerzo alto) y el segundo agente Claude dieron `VEREDICTO: ACUERDO` sobre v4.19, sin hallazgos CRÍTICA/ALTA abiertos; el Claude principal (editor y árbitro) también. Informes: `docs/planes/discusion/ronda-19-luna.md` y `ronda-19-claude.md`.

**Recorrido:** ronda 14 (N-23, N-24) → v4.15; ronda 15 (N-25, N-26, C-1, C-2) → v4.16; ronda 16 (N-27, C-3, C-4) → v4.17; ronda 17 (N-28, C-5) → v4.18; ronda 18 (N-29) → v4.19; ronda 19: acuerdo.

**Precisión editorial posterior al acuerdo (O-Q, del segundo agente):** el criterio 3 de §1.2 y la fila `REVIEW_REQUIRED → PAID` de §4 aclaran que el override D5 solo procede sobre un pago ya liquidado y registrado. No cambia ninguna garantía ni contrato; Luna no la vio en la ronda 19 y se ofrece a su lectura en la siguiente revisión del plan.

**Queda abierto para quien decide (no lo resuelven los revisores):**
1. Decisión del Líder sobre el anticipo en reprogramaciones (`replacesAppointmentId`) y su tratamiento contable (Gate-P).
2. Resultados del B3-spike con Pey (idempotencia, `getCharge`, campos firmados, vigencia del QR, secreto por cuenta): go/no-go antes de B6/B8.
3. Calendario realista (F-10) y las estimaciones por tarea.
4. Dictamen legal y contable (Q-L1…Q-L9) antes de Gate-P.
5. Las nueve autorizaciones 1.3 de Julio Cuellar; ninguna fase se implementa sin ellas.
6. El plan sigue siendo un plan: sin código, Jira ni Confluence tocados.
