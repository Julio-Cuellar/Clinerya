# Exploración de Clinerya — rama `fix/Pagos-Pey/CoDi,-chatbot-y-módulos-de-cita-y-ventas`

> Fecha: 2026-12-07 · Último commit de la rama: `0649562` (2026-09-30)
> Estado frente a `main`: **197 commits adelante, 169 atrás** (merge-base `b4c21cc`, 2026-09-24).
> Diferencia: 534 archivos, +33 019 / −355 líneas.

Documento de referencia de lo que hay hoy en el proyecto y en esta rama, para planear el trabajo de
**pagos Pey/CoDi**, **chatbot** y **módulos de cita y ventas**.

---

## 1. Resumen ejecutivo

- **Pey / CoDi: no existe nada todavía.** No hay código, migración ni pasarela de pago en todo el repo
  (tampoco Stripe, Mercado Pago, Conekta, Openpay). El nombre de la rama es el objetivo, no lo hecho.
- **Lo que la rama sí trae** (casi todo con TDD en pares RED → GREEN, fases R1, S1–S6):
  - Módulo nuevo **`clinerya-automation`**: asistente de WhatsApp (Meta Cloud API) con agente sobre
    **Gemini** (function calling), solicitudes de cita que aprueba el médico, recordatorios con botones,
    atención humana en el chat y tiempo real por WebSocket/STOMP.
  - **Catálogo de servicios** con reglas (precio fijo/variable, duración, descripción para el asistente).
  - **Cita con servicio del catálogo** y cupos por duración; confirmación de cita por el paciente.
  - **Ingreso estimado** en agenda (frontend).
  - Outbox transaccional para eventos de dominio (V56).
- **Salud de la rama:** compila; **1522 tests backend en verde** (0 fallos, 0 omitidos) y **70 tests
  frontend en verde** (11 archivos Vitest).
- **Bugs reales detectados** (sección 9): el más grave, el chatbot **ignora la duración del servicio**
  al ofrecer horarios en producción.

---

## 2. Arranque local (lo que se hizo y lo que hay que saber)

### Herramientas
| Pieza | Versión / ubicación | Nota |
|---|---|---|
| JDK | Temurin **21** (`C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`) | El JDK 26 del sistema **no sirve**: Lombok 1.18.34 no lo soporta |
| Maven | 3.9.16 en `~/tools/apache-maven-3.9.16` | No hay `mvnw` en el repo |
| Node | v24.15 / npm 12 | npm 12 bloquea el `postinstall` de esbuild; Vite funciona igual |
| Postgres | Docker `clinerya-postgres` → **puerto 5433**, BD `medicloud`, `postgres/root` | El Postgres 16 nativo (5432) tiene otra contraseña |
| RabbitMQ | Docker `clinerya-rabbitmq` → 5672 / panel 15672 (`guest/guest`) | Obligatorio para arrancar |

### Comando de arranque del backend (perfil local)
```bash
SPRING_PROFILES_ACTIVE=local \
MEDICLOUD_DB_URL=jdbc:postgresql://localhost:5433/medicloud \
MEDICLOUD_KEY_STORE_DIR=./.local-secrets \
GOOGLE_OAUTH_CLIENT_ID=local-dev-placeholder GOOGLE_OAUTH_CLIENT_SECRET=local-dev-placeholder \
java -jar clinerya-app/target/clinerya-app-<versión>.jar
```
Frontend: `cd clinerya-frontend && npm install && npm run dev` → http://127.0.0.1:5173
(proxy de Vite: `/api` y `/ws` → `127.0.0.1:8082`).

Usuario demo (seed): `demo@medicloud.local` / `Demo12345!` · Showcase: `showcase@medicloud.local` / `Showcase12345!`.

### Avisos importantes de esta rama
- ⚠️ **El perfil `local` borra la BD en cada arranque**: `application-local.yml` pone
  `app.flyway.reset-on-startup: ${APP_FLYWAY_RESET_ON_STARTUP:true}` (`clinerya-app/.../dev/DevDatabaseResetConfig.java`).
  Toda configuración de WhatsApp/Gemini cargada a mano se pierde al reiniciar. Para conservarla:
  `APP_FLYWAY_RESET_ON_STARTUP=false`. (Está bloqueado con perfil `prod`.)
- `dev-seed` y `showcase-seed` vienen **activados** en el perfil local.
- Tras cambiar de rama hay que **`npm install`** en el frontend (la rama agrega `@stomp/stompjs`) y
  **reconstruir el jar** (versión `0.10.0-beta.1`).
- `GoogleOAuthClient` lanza excepción si faltan `GOOGLE_OAUTH_CLIENT_ID/SECRET` → usar placeholders en local.
- El `/actuator/health` global puede salir `DOWN` (probablemente el indicador de correo, sin SMTP en
  `localhost:25`); liveness/readiness salen `UP`.
- **Docker Desktop en esta máquina** se rompe al reiniciar por sockets Unix bloqueados
  (`%LOCALAPPDATA%\Docker\run\dockerInference`, `%LOCALAPPDATA%\docker-secrets-engine\engine.sock`).
  Arreglo: cerrar Docker y renombrar esas dos carpetas.
- En `main` (no en esta rama) `GoogleOAuthClient`/`GoogleCalendarEventClient` tienen dos constructores
  sin `@Autowired` y el backend no arranca. Hay un arreglo guardado en `git stash` (`stash@{0}`).

### Variables de entorno
Obligatorias sin default (las cubre `application-local.yml`): `MEDICLOUD_DB_PASSWORD`, `JWT_SECRET`,
`MEDICLOUD_ENCRYPTION_KEY`, `GOOGLE_OAUTH_STATE_SECRET`.
Con default: `MEDICLOUD_DB_URL/USERNAME`, `RABBITMQ_*`, `MAIL_*`, `JWT_*_MS`, `APP_FRONTEND_BASE_URL`,
`APP_*SEED*`, `APP_AUDIT_OUTBOX_*`, `APP_TRUSTED_PROXY_COUNT`, `MEDICLOUD_KEY_STORE_DIR`,
`MEDICLOUD_SECURE_COOKIES`, `GOOGLE_*`, `GEMINI_BASE_URL`, `app.automation.*`, `app.realtime.allowed-origins`.
**La API key de Gemini y las credenciales de WhatsApp no van en env: se guardan cifradas por clínica en BD.**

---

## 3. Arquitectura general

- **Backend:** Spring Boot 3.5 / Java 21, Maven multimódulo, **hexagonal**. Paquete raíz `com.jclinical.<módulo>`.
  - `-domain`: reglas, casos de uso y puertos; sin Spring; depende solo de `clinerya-core`.
  - `-infra`: adaptadores web, persistencia (JPA/JDBC), mensajería y adaptadores entre módulos.
  - Los módulos se hablan por **puertos de entrada públicos** (use cases) o por **eventos**.
- **Frontend:** React 19 + Vite 6 + TS 5.8, sin router ni librería de estado.

### Módulos
| Módulo | Responsabilidad |
|---|---|
| `clinerya-core` | Kernel compartido: eventos, `DomainEventPublisherPort`, `DomainEventRoutingKeys`, permisos (`StaffPermission`), `FieldCipher` (AES-GCM) |
| `clinerya-messaging` | Outbox transaccional + RabbitMQ |
| `clinerya-users` | Registro, verificación, perfil, reset de contraseña (tiene también `-application`) |
| `clinerya-auth` | JWT, refresh cookie, lista negra, rate limiting, `SecurityConfig` |
| `clinerya-staff` | Personal, roles, permisos y overrides, nómina |
| `clinerya-clinics` | Clínicas, onboarding, consultorios, perfil público, admin que atiende (V55) |
| `clinerya-patients` | Pacientes, consentimiento de contacto (V57) |
| `clinerya-records` | Expediente clínico, notas, recetas, CIE-10, bitácora, compartir |
| `clinerya-attachments` | Adjuntos |
| `clinerya-inventory` | Materiales, movimientos, compras, reservas, venta de productos |
| `clinerya-treatments` | Catálogo de servicios, cotizaciones, visitas |
| `clinerya-agenda` | Citas, horarios, bloqueos, lista de espera, reserva en línea, apartados de cupo |
| `clinerya-integrations` | Google Calendar (OAuth + sync) |
| `clinerya-cash` | Caja: sesiones, tickets (cobros), gastos, cobros pendientes |
| `clinerya-accounting` | Asientos contables, estado de resultados, cuentas bancarias |
| `clinerya-notifications` | Notificaciones internas |
| `clinerya-automation` | **Nuevo:** chatbot WhatsApp + Gemini |
| `clinerya-collaboration` | Acceso externo al expediente |
| `clinerya-app` | Arranque, ensamblaje, Flyway, seeders, tests ArchUnit |

### Eventos y mensajería
- **Outbox (V56):** `messaging.outbox_events`. Se escribe en la misma transacción que el cambio de negocio
  (`OutboxDomainEventPublisher` → `JdbcOutboxStore`) y `OutboxRelayScheduler`/`OutboxRelay` lo envía a
  RabbitMQ (`RabbitOutboxEventSender`). Lo entregado se borra.
- **RabbitMQ:** exchange topic `jclinical.domain.events`, DLX `jclinical.dlx`; routing keys
  `dominio.accion` (`appointment.confirmed`, `payment.registered`, `whatsapp.message.received`…), JSON.

### Seguridad y multi-clínica
- Access JWT 30 min (Bearer, en `localStorage`) + refresh 7 días en cookie HttpOnly; revocación (V47).
- **Permisos sin anotaciones:** los servicios de dominio llaman
  `StaffPermissionCheckerPort.hasPermission(clinicId, userId, StaffPermission.X)` (rol + overrides V28).
- Clínica actual: va en la ruta `/api/v1/clinics/{clinicId}/...`; `ClinicAccessInterceptor` valida membresía.
- `RateLimitingFilter` (por IP y ruta) y `WebhookRateLimiter` (webhook WhatsApp, 600/min).
- ArchUnit: `PermissionEnforcementArchTest` (controladores con usuario real) y `AutomationIsolationArchTest`.

### Base de datos
- Flyway: 70 migraciones (V1–V34, V40–V75; **no existen V35–V39**). Esquemas por módulo desde V24.
- **Siguiente migración libre: V76.**
- Nuevas en esta rama: V55–V75 (automation, outbox, consentimiento, booking holds, catálogo, servicio en cita, recordatorios).

### Frontend
- `src/app/App.tsx` enruta por `window.location.pathname`; `AppShell.tsx` cambia de módulo con `useState`
  (`app/constants/modules.ts`).
- `src/shared/api/api.ts`: cliente `fetch` con `credentials: "include"`, refresh único ante 401
  (`sessionRefresh.ts`).
- Estilos en un único `src/styles.css` (~8570 líneas). Alias `@app`, `@modules`, `@shared`.
- 15 módulos: accounting, agenda, auth, automation, cash, clinics, collaboration, dashboard, inventory,
  notifications, patients, records, settings, staff, treatments.

### CI y convenciones
- `.github/workflows/ci.yml` (Java 21, `mvn verify` + Sonar, JaCoCo sin umbral en esta rama),
  `dependency-scan.yml`, `secret-scan.yml`.
- **TDD estricto:** commits `test(<módulo>): ... (RED)` → `feat|fix(<módulo>): ... (GREEN, Sn)`, en español.

---

## 4. Pagos, caja y ventas (base para Pey / CoDi)

### Cómo funciona hoy
- **Forma de pago = enum Java** `clinerya-cash-domain/.../model/PaymentMethod.java` → `CASH, TRANSFER, CARD, CHECK`.
  - Se guarda como string en `cash.cash_payment_lines.method`, con **CHECK constraint** en
    `V1__init_schema.sql:490` (sin nombre explícito; probablemente `cash_payment_lines_method_check`).
- **`Ticket`** (cobro): folio, total, descuento, `quotationId`, estado `ACTIVE/VOIDED`, varias `PaymentLine`
  (`method, amount, reference, bankAccountId`).
- **Validación** en `TicketService.validatePaymentLines()`: todo lo que no es `CASH` exige `bankAccountId`
  de una cuenta de contabilidad activa de tipo `DEBIT` (`CashBankAccountValidatorAdapter`).
- Con cotización: no puede exceder el saldo; si queda saldo es anticipo (`fullyPaid=false`).
- **Corte de caja** (`CashSessionService.closeSession`): apertura + efectivo − gastos (solo suma `CASH`).
- **Evento** `payment.registered` (`PaymentRegisteredEvent`: `cashAmount`, `nonCashAmount`, `nonCashLines`).
- **Contabilidad** (`JournalEntryService.recordPaymentRegistered`, idempotente): efectivo → 11100 Caja;
  no efectivo → 11200 Bancos (por cuenta); haber 41000 Ingresos o 21100 Anticipos.
- **Endpoints:** `/api/v1/clinics/{clinicId}/tickets` (POST, GET, `by-session`, `by-quotation`,
  `by-patient`, `pending-appointment-charges`, `{id}/void`, `quotation-balance/{id}`), `/cash-sessions`, `/cash-expenses`.
- **Frontend:** `src/modules/cash/types.ts` (`PaymentMethod`, `PAYMENT_METHOD_LABELS`),
  `src/modules/cash/screens/CajaScreen.tsx` (~1840 líneas; modal de cobro multilínea, select ~l.630,
  validación ~l.479), `src/shared/api/api.ts:834-870`.

### Huecos actuales en ventas/pagos
- Modelo **síncrono**: el ticket nace `ACTIVE` y el asiento se genera al instante. **No hay estado
  "pendiente de confirmación" ni conciliación**, necesarios para CoDi (cobro asíncrono por QR/SPEI).
- **Anular un ticket no publica evento** → el asiento contable no se revierte.
- No hay cálculo de cambio.
- **Venta de inventario** (`Material.saleEnabled`, `registerSaleExit`) **no genera cobro**; el ticket exige
  `patientId` (no hay venta a público en general).
- `PatientCareScreen.tsx:535` manda a caja siempre con `method: "CASH"`.
- `PaymentRegisteredEvent.method` es un string libre.

### Puntos de contacto para agregar CoDi / Pey
1. `PaymentMethod.java` (nuevos valores).
2. Migración **V76**: DROP/ADD del CHECK de `cash.cash_payment_lines.method`.
3. `TicketService.validatePaymentLines` (cuenta destino, referencia / clave de rastreo).
4. `JournalEntryService` (sirve tal cual si es síncrono; si es asíncrono, cuenta transitoria).
5. Frontend: `cash/types.ts`, `CajaScreen.tsx` (QR, estado del cobro); `ExpedienteScreen` toma las etiquetas solo.
6. Si hay integración real con el proveedor: puerto de salida en `cash-domain`, adaptador en `cash-infra`,
   controlador de webhook (patrón de `clinerya-automation/.../in/webhook/`: firma HMAC + rate limiter),
   ruta pública en `SecurityConfig`, estado pendiente en ticket/línea.
7. Seeds (`ShowcaseDataSeeder`) y tests (`TicketServiceTest`, `JournalEntryServiceTest`…).

---

## 5. Chatbot — `clinerya-automation`

### Flujo de punta a punta
1. **Webhook** `GET/POST /api/v1/public/whatsapp/{webhookKey}` (`WhatsAppWebhookController`) →
   `WhatsAppWebhookService`: firma HMAC `X-Hub-Signature-256` por clínica, parseo, deduplicación
   (`inbound_message_ids`), guarda historial y publica `whatsapp.message.received` por el outbox.
2. **Cola** `automation.whatsapp.message.received` → `InboundWhatsAppProcessor` (si escribe un médico se
   le contesta que use Clinerya; si no es texto, aviso fijo).
3. **Agente:** `AgentConversationService.handle` → `ConversationAgent.run` → `GeminiConversationModel`.
4. **Salida:** `RecordingOutboundQueue` (`automation.outbound_messages`) → `OutboundDispatchScheduler` →
   `MetaWhatsAppSender`. Dentro de 24 h: texto libre (≤3 botones o lista 4–10); fuera: plantilla aprobada.
   Reintentos 1/5/15/60 min (5 intentos).

### Agente
- Conversación vence a los 30 min; memoria = últimas 12 h / 20 mensajes.
- Hasta 6 pasos y 3 burbujas por turno; 3 fallos/“no entendí” seguidos → pasa a persona.
- **`GroundingGuard`:** toda cifra, URL o correo debe venir de una herramienta o de lo ya dicho; los
  precios nunca salen de lo que escribió el paciente. Corrige una vez y oculta ids internos.
- Los botones de confirmar/cambiar y los del recordatorio se resuelven **en código**, sin pasar por el modelo.

| Herramienta | Qué hace |
|---|---|
| `info_clinica` | Datos, horario y FAQ |
| `servicios_y_precios` | Catálogo (precio o “desde” solo si `show_prices`) |
| `medicos` | Médicos |
| `buscar_horarios` | Hasta 10 cupos reales según duración del servicio (ver bug 9.1) |
| `mis_citas` | Próximas citas del que escribe |
| `proponer_cita` / `proponer_cancelacion` / `proponer_reprogramacion` | Dejan acción pendiente cifrada (`agent_pending_actions`) |
| `confirmar_accion` | Ejecuta en 30 min: agendar/reprogramar → solicitud al médico; cancelar → cancela y avisa |
| `elegir_propuesta` | Elegir horario propuesto por el médico |
| `pedir_consentimiento` / `aceptar_consentimiento` / `registrar_paciente` | Alta de paciente nuevo |
| `no_entendi` / `pasar_a_persona` | Control del flujo |

### Solicitudes de cita y recordatorios
- `AppointmentRequestService.submit` aparta el cupo y avisa al médico; el médico acepta, rechaza o propone
  hasta 3 horarios. Vencen a las 24 h. Reprogramar cancela la original solo al aprobar.
- **Recordatorios (S6):** eventos de agenda → `automation.appointment_reminders` (`sendAt` = inicio − 24 h
  por defecto; no se programa si faltan < 2 h). Scheduler cada 5 min. Plantilla con 3 botones:
  Confirmo (confirma en agenda), Cancelar (pide confirmar), Reprogramar (pasa al agente).

### Otros
- Canal del médico (aviso de solicitudes y recordatorio a las 4 h), historial de chats cifrado con
  bitácora de acceso y purga por retención, ficha de contacto, atención humana firmada.
- **Tiempo real:** STOMP sobre `/ws`; tópicos `/topic/clinics/{id}/chats` y
  `/topic/clinics/{id}/doctors/{staffId}/appointment-requests`.
- **Gemini:** `POST {base}/v1beta/models/{modelo}:generateContent`, `x-goog-api-key`; modelo por defecto
  `gemini-2.5-flash`; temperatura 0.7; 1 reintento ante 429/5xx.
- **WhatsApp:** Meta Graph `v23.0` `/{phoneNumberId}/messages`.
- **Tablas** (esquema `automation`): conversations, appointment_requests, outbound_messages,
  clinic_channel_settings, channel_settings_audit, inbound_message_ids, chat_messages, chat_access_log,
  doctor_channels, registration_drafts, agent_pending_actions, chat_attention_log, chat_contacts,
  appointment_reminders.
- **Endpoints:** `appointment-requests` (bandeja del médico), `automation/settings` (whatsapp, gemini,
  assistant, templates, enabled, verify-token, test-connection), `automation/assistant-profile`,
  `assistant-status`, `automation/chats`, `chat-access-log`, `chats/{phone}/attention|contact|messages`,
  `automation/doctor-channels`.
- **Aislamiento:** solo usa puertos públicos de agenda, patients, clinics y treatments; SQL limitado a
  `automation.*` (`AutomationSqlScopeTest`, `AutomationIsolationArchTest`). Excepción: `SlotBookingAdapter`
  recibe la clase concreta `OnlineBookingService`.

### Deuda en el chatbot
- **Motor anterior muerto:** `ConversationService` (478 líneas), `NewPatientRegistration`,
  `IntentInterpreterPort`, `GeminiIntentInterpreter` ya no se usan; `RegistrationDraftCleanupScheduler`
  sigue corriendo sobre `registration_drafts` sin uso.
- Inyección por setter (`setAppointmentCancellation`, `set*Replies`): si falta el cableado falla en silencio.
- Logs de diagnóstico en `WARN` (`>>>> [AGENTE]`) que incluyen texto de respuestas.
- Sin API key de Gemini la clínica no puede usar el asistente (cada turno falla y al 3º pasa a persona).

---

## 6. Citas — `clinerya-agenda`

- **Estados:** `SCHEDULED → CONFIRMED → COMPLETED | CANCELLED | NO_SHOW` (los 3 últimos terminales).
- **S2:** la cita guarda copia del servicio (`serviceId`, `serviceName`, `servicePricing`, `servicePrice`
  solo si es fijo); si no llega hora de fin se calcula con la duración.
- `AppointmentService.create` valida permiso, paciente, doctor activo, horario, choques, apartados
  activos, consultorio y bloqueos. Series de 1–52 repeticiones.
- **Reserva en línea** (`OnlineBookingService`): cupos por duración, `holdSlot` con
  `pg_advisory_xact_lock`, `bookHeldSlot`, `cancelByPatient`, `confirmByPatient` (S6 → `appointment.confirmed`).
  Ajustes: cupo de 30 min y 2 h de anticipación por defecto (V59: `slot_holds`, `online_booking_settings`,
  `doctor_booking_preferences`).
- **Eventos:** `appointment.scheduled|rescheduled|cancelled|confirmed|deleted`, `material.reservation.*`.
  Consumidores: automation (recordatorios) e integrations (Google Calendar).
- **Endpoints:** `/api/v1/clinics/{clinicId}/appointments` (+ `series`, `reschedule`, `status`,
  `without-patient`, `assign-patient`…), `/doctors`, `/schedule`, `/room-blocks`, `/online-booking/settings`,
  `/api/clinics/{id}/waiting-list` (sin `v1`).
- **Frontend:** `AgendaScreen.tsx` (selector de servicio, hora fin por duración), `agenda/logic/revenue.ts`
  (ingreso estimado: presupuestos ligados + precios fijos; variables aparte como “por definir”).

## 7. Catálogo de servicios y cotizaciones — `clinerya-treatments`

- **S1:** `TreatmentCatalogItem` + `pricingType` (FIXED / VARIES_BY_PATIENT) y `availableInAssistant`.
  Reglas: precio obligatorio si es fijo; duración obligatoria 1–600 min; descripción 20–300 caracteres si
  el asistente lo ofrece (V72: `default_price` nullable + check).
- Ruta pública para el chatbot: `PublicTreatmentCatalogUseCase`.
- Cotizaciones `DRAFT → SENT → ACCEPTED`; solo una `ACCEPTED` admite tickets en caja.
- Endpoints: `/treatment-catalog` (CRUD + `/seed`), `/patients/{pid}/quotations` (+ `visits`).
- Frontend: `treatments/logic/catalogRules.ts` (espejo de las reglas), `TreatmentCatalogModal.tsx`,
  `TreatmentCatalogPanel.tsx`, `QuotationEditorScreen`, `PatientCareScreen`.

## 8. Pacientes y clínicas (cambios de la rama)
- **Consentimiento de contacto (V57):** `ContactConsent`, texto versión `2026-09-v1`, fuentes
  CLINIC_REGISTRATION / CLINIC_UPDATE / WHATSAPP_CHAT. Endpoints `GET /patients/contact-consent-text`,
  `PUT /patients/{id}/contact-consent`.
- **Clínicas:** perfil público (`GetClinicPublicProfileUseCase`) para el chatbot; admin que atiende
  pacientes (V55 `attends_patients`, `PUT /clinics/{id}/setup`).

---

## 9. Bugs y riesgos detectados (verificados en código)

| # | Severidad | Hallazgo | Dónde |
|---|---|---|---|
| 9.1 | **Alta** | El chatbot ofrece cupos **sin respetar la duración del servicio**: el bean `@Primary` `TransactionalOnlineBookingUseCase` no sobrescribe `findAvailableSlots(..., durationMinutes)` y cae en el `default` de la interfaz, que la descarta. Los tests no lo ven porque usan `OnlineBookingService` directo. | `agenda-domain/.../ports/in/OnlineBookingUseCase.java:24`, `agenda-infra/.../TransactionalOnlineBookingUseCase.java:30` |
| 9.2 | Media | **Nadie consume `appointment.confirmed`** (no hay cola enlazada; Google Calendar no se entera). | `AppointmentService.java:341` |
| 9.3 | Media | Las **series de citas no llevan servicio** y el `seriesId` se asigna después de publicar `scheduled`. | `AppointmentService.createAppointmentSeries` |
| 9.4 | Media | `assignPatient` pone `CONFIRMED` con `setStatus`, sin validar estado terminal ni publicar evento. | `AppointmentService` |
| 9.5 | Media | Al reagendar no se recalcula la hora fin por servicio (backend y frontend; solo `chooseService` lo hace). | `AgendaScreen.tsx:~349` |
| 9.6 | Media | Precios variables sin referencia entran como **$0** en presupuestos/visitas (`defaultPrice ?? 0`). | `QuotationEditorScreen`, `PatientCareScreen` |
| 9.7 | Media | Anular ticket no revierte el asiento contable. | `TicketService` / accounting |
| 9.8 | Baja | `PUT /patients/{id}/contact-consent` solo valida membresía, no un permiso concreto. | patients-infra |
| 9.9 | Baja | Rendimiento: `PatientSnapshotAdapter.findByPhone` recorre todos los pacientes en cada mensaje; `visitSummary` carga todas las citas. | automation-infra |
| 9.10 | Baja | Mojibake “pasÃ³” en `validateFutureStart`; `waiting-list` sin `/v1`; reloj `systemDefaultZone` con `LocalDateTime` (depende de la zona del servidor). | agenda |
| 9.11 | Info | Servicios viejos sin duración ya no se pueden editar sin agregarla (avisar en UI). | treatments |

---

## 10. Relación con `main` (riesgo al fusionar)

`main` tiene 169 commits que esta rama no tiene, casi todos de **cobertura de tests** (PR #7
`test/cobertura-unitaria`): ~85 tests de frontend con Testing Library/jsdom + `vitest.config.ts`, tests
backend en todos los módulos, `clinerya-coverage/pom.xml` (jacoco-aggregate),
`tools/coverage/coverage_summary.py` y gate de CI del **85 %** combinado (backend 81.30, frontend 69.48).
También borra el `Caddyfile` y toca `ClinicRoomService`, `IncomeStatementService`, `QuotationItem`,
los clientes de Google y `ContabilidadScreen.tsx`.

- **Riesgo alto de conflicto:** `pom.xml` raíz, `pom.xml` de varios `*-domain`, `package.json` /
  `package-lock.json`, `ClinicRoomService.java`.
- **Riesgo medio:** `ci.yml`, `Caddyfile`, tests de `main` que compilan contra firmas que la rama cambió
  (agenda, treatments, records, `DevDataSeeder`) → rupturas de compilación sin conflicto de texto; el
  gate del 85 % probablemente falle con el código nuevo de automation.
- **Riesgo bajo:** migraciones (`main` no agrega ninguna) y YAML.
- Los planes/billing (CLINYA-24..28) **no** están en `main`: viven en `origin/CLINYA-1-integracion-planes`.

---

## 11. Ramas remotas
`main`, `fix/Pagos-Pey/CoDi,-chatbot-y-módulos-de-cita-y-ventas` (actual), `feat/automatizacion-agentica`,
`CLINYA-1-integracion-planes`, `feat/nomina-permisos-y-reestructura`, `fix/admin-atiende-pacientes`,
`fix/npm-audit-vulnerabilities`, `test/cobertura-unitaria`, `claude/zen-cray-59613e`.
