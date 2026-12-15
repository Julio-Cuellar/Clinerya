Plan ECC · diseño previo a implementación

# Pagos, planes de tratamiento y suscripciones de Clinerya

Contratos, estados, datos y eventos para integrar anticipos de citas con CoDi/Pey y cobrar las suscripciones de los consultorios con Stripe y gestionar los planes de tratamiento creados por el médico, su entrega y respuesta del paciente. El documento separa lo que ya existe en la rama de lo que proponemos agregar.

  Base revisada: origin/feat/automatizacion-agentica · 0649562 ·   Corte de análisis: 3 dic 2026 ·   Existe en la rama ·   Propuesto ·   Decisión pendiente ·   Plan por sprints · sin código ·

## Resumen ejecutivo

El objetivo es dejar contratos y reglas listos para que tres personas puedan avanzar en paralelo sin que el chatbot invente cobros, estados o decisiones clínicas.

**Pago de la consulta** **Paciente → clínica, por CoDi/Pey**

El dinero va directo a la cuenta destino de la clínica o grupo. Clinerya guarda el estado y lo reporta.

**Pago de la plataforma** **Clínica → Clinerya, por Stripe**

Planes, renovación, límites y permisos. Es un flujo distinto al anticipo del paciente.

**Fuente de verdad** **Backend y eventos verificados**

El modelo conversa y solicita acciones; el backend valida condiciones y confirma el pago/cita.

**Estrategia de entrega** **Módulos primero; microservicio después**

El repositorio es un monolito modular Spring con RabbitMQ y outbox. Propuesta: crear límites de dominio extraíbles, sin sumar despliegues distribuidos al primer corte.

**Regla central:** solo se genera un QR después de que existe una cita elegible, el consultorio/doctor aprobó lo que le corresponde aprobar, el precio es determinista y el paciente aceptó el monto. La cita se confirma únicamente después de validar el webhook de Pey y confirmar que la reserva sigue vigente.

**Sobre el QR:** el UUID interno impide reusar el intento dentro de Clinerya, pero no convierte el QR CoDi en un cobro de un solo uso. Pey documenta que un QR puede recibir más de un pago antes de vencer; cada transacción debe conciliarse por separado.

## Lo que ya existe y la brecha real

Base tomada de `origin/feat/automatizacion-agentica`; no se cambió ni se hizo checkout de esa rama.

| Área | Existe en la rama | Qué se agrega o ajusta |
| --- | --- | --- |
| Paciente por WhatsApp | Busca contactos por clínica y número. Si no hay paciente, registra consentimiento y datos básicos; no exige expediente previo. Si el teléfono corresponde a varias personas, pide seleccionar a cuál se refiere. | Conservar esta bifurcación. El cobro requiere paciente existente identificado o paciente nuevo ya registrado, no “paciente previamente verificado”. |
| Agente y herramientas | El modelo propone respuestas/llamadas; el backend ejecuta herramientas de precios, médicos, horarios, registro y solicitudes. Hay grounding guard, texto final controlado por el código y guardas contra afirmar que una cita quedó agendada sin confirmación. | Agregar herramientas explícitas y tipadas para crear/consultar un intento de pago. El modelo nunca recibe una herramienta para fijar monto o simular “pagado”. |
| Agenda | Las solicitudes tienen estados `PENDING`, `OPTIONS_PROPOSED`, `BOOKED`, `REJECTED`, `DECLINED` y `EXPIRED`. El doctor acepta/rechaza o propone horarios; hay apartados temporales. | Acoplar la aprobación del doctor con el anticipo. Recomendación: crear QR después de la aprobación requerida; mantener la cita sin confirmar hasta el webhook válido. |
| Odontología y precios | `Quotation`/`QuotationItem` ya modelan cotización aceptada, partidas, diente con numeración FDI y avance. El catálogo distingue precios fijos y variables. | Usar cotización/partida o precio fijo aprobado como autoridad del monto. La política de secuencia/elección del paciente no está explícita en la partida; agregar regla clínica o mantener derivación al doctor. |
| Claves de integración | `ChannelSettings` guarda por clínica WhatsApp y Gemini; el adaptador cifra secretos con `FieldCipher`, no los devuelve al navegador, audita cambios y requiere probar conexiones. | Aplicar el mismo patrón a la credencial Pey por cuenta/consultorio. La clave Stripe de Clinerya es del backend y no se solicita a cada clínica. |
| Mensajería | RabbitMQ usa `jclinical.domain.events`, claves en `DomainEventRoutingKeys`, colas durables, DLX y outbox transaccional en `clinerya-messaging`. | Agregar constantes, records de eventos, colas, bindings, listeners idempotentes y salida por outbox para los eventos nuevos. |
| Pagos digitales y planes SaaS | No se encontró integración Pey/CoDi ni Stripe, ni flujo de distribución/aceptación de planes por documento en la rama revisada. | Crear los contextos propuestos de pagos de paciente y suscripción SaaS. |

Referencias de patrón: `clinerya-automation/.../AgentConversationService.java`, `ConversationAgent.java`, `AppointmentRequestService.java`, `ChannelSettingsService.java`, `JdbcChannelSettingsRepository.java`; `clinerya-treatments/.../Quotation.java`, `QuotationItem.java`, `TicketService.java`; `clinerya-messaging/.../OutboxDomainEventPublisher.java`.

## Arquitectura propuesta

Separar el pago del paciente del cobro de suscripción de Clinerya. Las cajas nuevas son módulos de dominio propuestos dentro del despliegue modular actual, salvo el evaluador antifraude Python, aislado como servicio interno. Cada clínica configura su propia cuenta Pey; grupos médicos quedan fuera de alcance. Payments conserva los estados de pago. Tratamientos versiona el plan y Notificaciones entrega el PDF por correo/WhatsApp.

```mermaid
flowchart LR
    P[Paciente] --> WA[WhatsApp]
    WA --> AUTO[clinerya-automation<br/>conversación y tools]
    AUTO --> AGENDA[clinerya-agenda<br/>solicitud, apartados y cita]
    AUTO --> TRAT[clinerya-treatments<br/>catálogo y cotización]
    AUTO -->|comando síncrono CreatePaymentIntent| PAY[clinerya-payments<br/>intento, estados e idempotencia]
    PAY -->|API HTTPS| PEY[Pey / CoDi]
    PEY -->|webhook firmado HTTPS| PAY
    PAY -->|HTTP interno sync PRE_QR| FRAUD[clinerya-fraud Python]
    PAY -->|outbox / RabbitMQ| BUS[(jclinical.domain.events)]
    BUS --> AGENDA
    BUS --> AUTO
    BUS -->|fraud.assessment.requested| FRAUD
    FRAUD -->|fraud.assessment.completed| BUS
    BUS -->|payment.codi.confirmed| CASH[clinerya-cash<br/>ticket online y ventas diarias]
    CASH -->|payment.registered| BUS
    BUS -->|payment.registered| ARE[clinerya-accounting]
    BUS -->|billing.invoice.paid| ARE
    BUS --> RISK[notificaciones y revisión manual]
    CLINIC[Admin de clínica] --> WEB[Frontend Clinerya]
    WEB --> BILL[clinerya-billing<br/>planes y entitlements]
    BILL --> STRIPE[Stripe Checkout]
    STRIPE -->|webhook firmado HTTPS| BILL
    BILL -->|outbox: invoice.paid + subscription.changed| BUS
    WEB -->|consulta de cobros por doctor| PAY
    BILL -.->|permiso síncrono por feature| AUTO
```

Las llamadas entre módulos en el monolito pueden ser puertos/casos de uso in-process; se muestran como contratos para permitir trabajo paralelo. Los proveedores externos se invocan por adaptadores.

### Pago paciente–clínica

**Propietario propuesto:** `clinerya-payments`. Mantiene el intento, QR, transacciones y relación cita/doctor. La integración con Pey queda detrás de un puerto/adaptador. Los fondos van directo a la cuenta destino del comercio habilitado.

### Suscripción clínica–Clinerya

**Propietario propuesto:** `clinerya-billing`. Mantiene Plan, Subscription y Entitlements; llama a Stripe para Checkout y consume webhooks firmados. Suscripciones activan permisos solo desde eventos verificados.

## Modelo de datos por módulo propietario

Cada ER representa tablas que pertenecen a una sola base/módulo. Las relaciones y FKs se dibujan únicamente dentro del módulo; entre módulos viajan UUIDs en comandos/eventos, sin joins ni FKs entre bases. Los nombres snake_case son nombres lógicos propuestos, sujetos a la convención de migraciones actual.

**Regla de propiedad:** Payments no crea FK a Agenda, pacientes o tratamientos; Billing no crea FK a clínicas fuera de su contexto; Accounting recibe identificadores externos y concilia con su propio registro. Los eventos/outbox conectan dominios, no las tablas.

| Módulo dueño | Tablas existentes que conserva | Nuevas tablas propuestas | Tablas existentes a modificar |
| --- | --- | --- | --- |
| `clinerya-treatments` / `treatments` | `treatment_catalog_items`, `quotations`, `quotation_items` | `treatment_plan_versions`, `treatment_plan_version_items`, `treatment_plan_documents`, `treatment_plan_responses`, `clinic_treatment_policies` | Sin alteración obligatoria; obtener la versión vigente de `treatment_plan_versions`. Los snapshots inmutables viven en tablas nuevas. |
| `clinerya-payments` / `payments` (nuevo schema) | Sin tablas de pagos CoDi previas identificadas. | `pey_integrations`, `clinic_payment_policies`, `payment_intents`, `payment_transactions`, `pey_webhook_inbox`, `fraud_reviews` | Ninguna de otros módulos. |
| `clinerya-billing` / `billing` (nuevo schema) | Sin tablas de Stripe/suscripción identificadas. | `plans`, `plan_entitlements`, `clinic_subscriptions`, `billing_invoices`, `stripe_webhook_inbox` | Ninguna de otros módulos. |
| `clinerya-automation` / `automation` | `conversations`, `appointment_requests`, `outbound_messages` | Ninguna para el MVP. | Sin cambios de esquema requeridos; los request/appointment/hold IDs siguen siendo referencias a Agenda. |
| `clinerya-agenda` / `agenda` | `appointments`, `slot_holds`, `appointment_quotation_items`, `online_booking_settings` | Ninguna para el MVP. | Reemplazar el CHECK de `appointments.status`; agregar autorreserva preautorizada y duración del hold a `online_booking_settings`. |
| `clinerya-cash` / `cash` | `cash_tickets`, `cash_payment_lines` | Ninguna. | Permitir tickets CODI sin sesión de caja, guardar origen/PaymentIntent/doctor, permitir método CODI y contarlos en ventas diarias. |
| `clinerya-accounting` / `accounting` | `journal_entries`, `journal_lines` (ledger existente). | `external_payment_receipts` solo para facturas Stripe de suscripción. | CoDi llega por el ticket de Cash y el evento existente `payment.registered`; Stripe llega por `billing.invoice.paid`. |
| Notifications / Messaging | Notificaciones y outbox existentes. | Ninguna tabla de dominio obligatoria; PDF binario en storage, con metadata dueña de Treatments. | Consumers de document.ready/responded y routing keys; no copiar tablas de Payments/Treatments/Billing. |

### 1. Treatments: cotización y plan clínico

Lo existente continúa siendo la fuente editable/catálogo. Cada vez que el doctor termina el plan se toma un snapshot numerado e inmutable; PDF y decisión se vinculan a esa versión. Patient/Doctor/Clinic IDs apuntan a otros propietarios y por eso no son FKs.

```mermaid
erDiagram
    TREATMENT_CATALOG_ITEMS ||--o{ QUOTATION_ITEMS : ofrece
    QUOTATIONS ||--|{ QUOTATION_ITEMS : contiene
    QUOTATIONS ||--o{ TREATMENT_PLAN_VERSIONS : versiona
    TREATMENT_PLAN_VERSIONS ||--|{ TREATMENT_PLAN_VERSION_ITEMS : congela
    QUOTATION_ITEMS ||--o{ TREATMENT_PLAN_VERSION_ITEMS : origen_snapshot
    TREATMENT_CATALOG_ITEMS ||--o{ TREATMENT_PLAN_VERSION_ITEMS : clasifica_snapshot
    TREATMENT_PLAN_VERSIONS ||--o{ TREATMENT_PLAN_DOCUMENTS : produce
    TREATMENT_PLAN_VERSIONS ||--o{ TREATMENT_PLAN_RESPONSES : recibe
    CLINIC_TREATMENT_POLICIES {
      UUID clinic_id PK
      string patient_selection_mode
      datetime updated_at
    }
    TREATMENT_CATALOG_ITEMS {
      UUID id PK
      string code
      string pricing_mode
      boolean active
    }
    QUOTATIONS {
      UUID id PK
      UUID clinic_id
      UUID patient_id
      UUID doctor_staff_id
      string status
      int current_version
    }
    QUOTATION_ITEMS {
      UUID id PK
      UUID quotation_id FK
      UUID catalog_item_id FK
      int tooth_number_fdi
      decimal amount
      int sequence_order
      boolean patient_choice_allowed
    }
    TREATMENT_PLAN_VERSIONS {
      UUID id PK
      UUID quotation_id FK
      int version_number UK
      UUID authored_by_doctor_id
      decimal total_amount
      string status
      datetime completed_at
      datetime valid_until
    }
    TREATMENT_PLAN_VERSION_ITEMS {
      UUID id PK
      UUID plan_version_id FK
      UUID source_quotation_item_id FK
      UUID catalog_item_id FK
      string display_name_snapshot
      int tooth_number_fdi
      int sequence_order
      boolean patient_choice_allowed
      decimal amount_snapshot
    }
    TREATMENT_PLAN_DOCUMENTS {
      UUID id PK
      UUID plan_version_id FK
      string storage_key
      string checksum
      string status
      datetime generated_at
    }
    TREATMENT_PLAN_RESPONSES {
      UUID id PK
      UUID plan_version_id FK
      UUID patient_id
      string decision
      string channel
      datetime responded_at
      string idempotency_key UK
    }
```

### 2. Payments: cuenta Pey, intento y transacciones CoDi

Todos los campos clinic/appointment/patient/doctor/treatmentPlan son UUIDs de correlación externos; las únicas FKs son entre tablas de Payments.

```mermaid
erDiagram
    PEY_INTEGRATIONS ||--o{ PAYMENT_INTENTS : crea
    PAYMENT_INTENTS ||--o{ PAYMENT_TRANSACTIONS : recibe
    PAYMENT_INTENTS ||--o{ PEY_WEBHOOK_INBOX : correlaciona
    PAYMENT_INTENTS ||--o{ FRAUD_REVIEWS : puede_requerir
    CLINIC_PAYMENT_POLICIES {
      UUID clinic_id PK
      string deposit_mode
      decimal deposit_value
      string currency
      datetime updated_at
    }
    PEY_INTEGRATIONS {
      UUID id PK
      UUID clinic_id UK
      string api_key_ciphertext
      string destination_account_id UK
      string status
    }
    PAYMENT_INTENTS {
      UUID id PK
      UUID clinic_id
      UUID appointment_id
      UUID patient_id
      UUID doctor_staff_id
      UUID charge_approval_id
      UUID treatment_plan_version_id
      decimal amount
      string currency
      string status
      string pey_qr_id
      string idempotency_key UK
      datetime expires_at
    }
    PAYMENT_TRANSACTIONS {
      UUID id PK
      UUID payment_intent_id FK
      string provider_transaction_id UK
      decimal received_amount
      datetime paid_at
      string reconciliation_status
    }
    PEY_WEBHOOK_INBOX {
      UUID id PK
      string webhook_id UK
      string transaction_id
      string payload_hash
      string processing_status
      UUID payment_intent_id FK
      datetime received_at
    }
    FRAUD_REVIEWS {
      UUID id PK
      UUID payment_intent_id FK
      UUID assessment_id UK
      decimal risk_score
      string policy_version
      string reason_codes
      string decision
      string status
      datetime created_at
    }
```

### 3. Billing: planes y cobro de suscripción con Stripe

clinic_id es el tenant de esta suscripción, no una FK a la tabla de clínicas. Los importes facturados a Clinerya quedan explícitos para contabilidad y deduplicación.

```mermaid
erDiagram
    PLANS ||--|{ PLAN_ENTITLEMENTS : define
    PLANS ||--o{ CLINIC_SUBSCRIPTIONS : asigna
    CLINIC_SUBSCRIPTIONS ||--o{ BILLING_INVOICES : factura
    PLANS {
      UUID id PK
      string code UK
      string stripe_price_id
      boolean active
    }
    PLAN_ENTITLEMENTS {
      UUID id PK
      UUID plan_id FK
      string feature_key
      string limit_value
    }
    CLINIC_SUBSCRIPTIONS {
      UUID id PK
      UUID clinic_id
      UUID plan_id FK
      string stripe_customer_id
      string stripe_subscription_id UK
      string status
      datetime current_period_end
      int grace_period_days
      string past_due_action
    }
    BILLING_INVOICES {
      UUID id PK
      UUID subscription_id FK
      string stripe_invoice_id UK
      string stripe_payment_intent_id
      decimal amount_paid
      string currency
      string status
      datetime paid_at
    }
    STRIPE_WEBHOOK_INBOX {
      UUID id PK
      string stripe_event_id UK
      string event_type
      string payload_hash
      string processing_status
      datetime received_at
    }
```

### 4. Automation: conversación y solicitudes de cita

`automation.appointment_requests` pertenece a Automation (V60); guarda `hold_id` y `appointment_id` como referencias a Agenda, sin FKs. No se crea una tabla para pagos ni para guardar copias del tratamiento.

```mermaid
erDiagram
    CONVERSATIONS ||--o{ APPOINTMENT_REQUESTS : origina
    CONVERSATIONS {
      UUID id PK
      UUID clinic_id
      string phone
      string state
      UUID patient_id
    }
    APPOINTMENT_REQUESTS {
      UUID id PK
      UUID conversation_id FK
      UUID clinic_id
      UUID patient_id
      UUID doctor_staff_id
      UUID hold_id
      UUID appointment_id
      string status
      datetime created_at
    }
    OUTBOUND_MESSAGES {
      UUID id PK
      UUID clinic_id
      string phone
      string status
      datetime created_at
    }
```

### 5. Agenda: apartados y confirmación de la cita

Solo tablas propias de Agenda. `appointments.status` incorpora `AWAITING_PAYMENT`; el evento confirmado lo transiciona a `CONFIRMED` cuando el hold local sigue vigente. Cualquier quotation/item UUID es referencia externa y no FK.

```mermaid
erDiagram
    APPOINTMENTS ||--o{ APPOINTMENT_QUOTATION_ITEMS : contiene
    ONLINE_BOOKING_SETTINGS {
      UUID clinic_id PK
      int slot_minutes
      boolean auto_reserve_preauthorized_services
      int payment_hold_minutes
    }
    APPOINTMENTS {
      UUID id PK
      UUID clinic_id
      UUID patient_id
      UUID doctor_staff_id
      UUID quotation_id
      string status
      string charge_approval_status
      UUID charge_approved_by_staff_id
      datetime charge_approved_at
      datetime scheduled_start
      datetime scheduled_end
      decimal service_price
    }
    SLOT_HOLDS {
      UUID id PK
      UUID clinic_id
      UUID doctor_staff_id
      UUID reference
      datetime start_at
      datetime expires_at
      string status
    }
    APPOINTMENT_QUOTATION_ITEMS {
      UUID appointment_id PK, FK
      UUID quotation_item_id PK
    }
```

### 6. Cash: ticket de venta para cobro CoDi

`clinerya-cash` consume `payment.codi.confirmed`, crea un ticket único por PaymentIntent y publica `payment.registered` hacia Accounting. El ticket online no pertenece a una sesión física de caja; se incluye en ventas diarias por clínica/fecha.

```mermaid
erDiagram
    CASH_TICKETS ||--|{ CASH_PAYMENT_LINES : cobra_con
    CASH_TICKETS {
      UUID id PK
      UUID clinic_id
      UUID patient_id
      UUID quotation_id
      UUID doctor_staff_id
      UUID external_payment_intent_id UK
      UUID cash_session_id
      string source_type
      decimal total_amount
      string status
      datetime created_at
    }
    CASH_PAYMENT_LINES {
      UUID id PK
      UUID ticket_id FK
      string method
      string reference
      decimal amount
    }
```

### 7. Accounting: recibos Stripe y conciliación

CoDi entra al ledger mediante el ticket creado en Cash y el evento existente `payment.registered`. Esta tabla nueva se reserva para recibos Stripe de suscripciones cobradas por Clinerya; los IDs de suscripción/clinica son referencias analíticas, sin FK cruzada.

```mermaid
erDiagram
    EXTERNAL_PAYMENT_RECEIPTS ||--o| JOURNAL_ENTRIES : contabiliza
    EXTERNAL_PAYMENT_RECEIPTS {
      UUID id PK
      string provider
      string provider
      string stripe_invoice_id UK
      UUID stripe_subscription_id
      UUID clinic_id
      decimal amount
      string currency
      string status
      datetime received_at
      UUID accounting_entry_id FK
    }
    JOURNAL_ENTRIES {
      UUID id PK
      string entry_type
      string account_code
      decimal amount
      string currency
      datetime posted_at
    }
```

En `clinerya-accounting`, `accounting.journal_entries` es la tabla existente del ledger. Unicidad por `stripe_invoice_id`; CoDi no crea esta fila porque su venta entra por Cash.

### Migraciones Flyway propuestas

La rama base revisada termina en `V75__automation_appointment_reminders.sql`. Flyway usa una secuencia global en `clinerya-app/src/main/resources/db/migration/`; las propuestas V76–V81 tocan únicamente el schema del módulo propietario. Son parte del plan, no SQL ejecutado.

| Archivo propuesto | Propietario/schema | Operaciones de esquema |
| --- | --- | --- |
| `V76__treatment_plan_versions_and_responses.sql` | Treatments / `treatments` | Crear `treatment_plan_versions`, `treatment_plan_version_items`, `treatment_plan_documents`, `treatment_plan_responses` y `clinic_treatment_policies`; FKs solo locales. La política por clínica controla orden/selección del paciente. |
| `V77__codi_payment_intents.sql` | Payments / `payments` | `CREATE SCHEMA payments`; crear `pey_integrations`, `clinic_payment_policies`, `payment_intents`, `payment_transactions`, `pey_webhook_inbox` y `fraud_reviews`. Una integración Pey por clinic_id. La política contiene modo/importe de anticipo; FraudReviews conserva score/version/motivos/decisión. Python no tiene tablas propias. |
| `V78__billing_stripe_subscriptions.sql` | Billing / `billing` | `CREATE SCHEMA billing`; crear `plans`, `plan_entitlements`, `clinic_subscriptions`, `billing_invoices` y `stripe_webhook_inbox`. Agregar a la suscripción por clínica `grace_period_days` y `past_due_action`; FKs solo Billing. |
| `V79__agenda_appointment_payment_status.sql` | Agenda / `agenda` | Ampliar el CHECK de `agenda.appointments.status` para `AWAITING_PAYMENT`; agregar a `online_booking_settings` autorreserva solo para preautorizados y `payment_hold_minutes`; persistir estado, doctor aprobador y fecha de aprobación del cobro en `appointments`. |
| `V80__accounting_external_payment_receipts.sql` | Accounting / `accounting` | Crear `external_payment_receipts` para recibos de Stripe: Stripe invoice ID único, subscription/clinic IDs de referencia, importe, moneda/estado y FK local a `journal_entries` cuando se contabilice. CoDi llega desde Cash. |
| `V81__cash_online_codi_tickets.sql` | Cash / `cash` | Permitir `cash_tickets.cash_session_id` nulo solo para origen `ONLINE_CODI`; añadir `source_type`, `external_payment_intent_id` único y `doctor_staff_id`; extender método de `cash_payment_lines` para `CODI`; incluir estos tickets en ventas diarias por clínica/fecha. |

**Sin migración para Automation:** `automation.appointment_requests`, `conversations` y `outbound_messages` ya existen (V58–V75). Este flujo no requiere campos de pago en ellas; pagos/tratamientos se resuelven por APIs y eventos. Si se decide persistir allí un estado adicional de conversación, se agrega una migración posterior, sin replicar estados de Payments.

**Límites entre módulos:** Las relaciones reales dibujadas dentro de cada ER se implementan como FKs locales. Identificadores de paciente, doctor, clínica, cita, plan, PaymentIntent, subscription e invoice que cruzan módulos son UUIDs de referencia sin FK. El enlace cruzado se resuelve al consumir eventos versionados e idempotentes.

**Nuevas tablas estimadas: 17.** Treatments 5, Payments 6, Billing 5 y Accounting 1. Agenda, Cash y Automation modifican tablas existentes; no agregan tablas. Notifications/Messaging usan las colas/outbox existentes.

## Máquinas de estado y guardas

ConversationState existente se conserva para la conversación. Se agrega una máquina para pago y una regla de transición para la cita; el LLM no escribe esos estados.

### Entrada del paciente y elegibilidad

```mermaid
flowchart LR
    START[Mensaje de WhatsApp] --> FIND{Número asociado a paciente}
    FIND -->|No| CONSENT[Consentimiento y alta actual]
    CONSENT --> NEW[Paciente registrado]
    FIND -->|Uno| KNOWN[Paciente identificado]
    FIND -->|Varios| SELECT[Elegir paciente]
    NEW --> SERVICE
    KNOWN --> SERVICE
    SELECT --> SERVICE[Consultar servicio o cotización]
    SERVICE --> RULE{Procedimiento autorizado por doctor}
    RULE -->|No / duda clínica| HUMAN[Derivar a clínica]
    RULE -->|Sí| PRICE{Monto determinista}
    PRICE -->|Variable sin cotización aceptada| HUMAN
    PRICE -->|Fijo o cotización aceptada| SLOT[Consultar y apartar horario]
    SLOT --> APPROVAL{Requiere aprobación médica}
    APPROVAL -->|Sí| DOCTOR[Esperar resolución del doctor]
    APPROVAL -->|No| QUOTE[Mostrar monto y anticipo]
    DOCTOR -->|Rechaza| RELEASE[Liberar horario]
    DOCTOR -->|Propone horario| CHOOSE[Paciente acepta opción]
    CHOOSE --> QUOTE
    DOCTOR -->|Aprueba| QUOTE
    QUOTE --> ACCEPT{Paciente acepta monto y condiciones}
    ACCEPT -->|No| RELEASE
    ACCEPT -->|Sí| CREATE[Backend crea PaymentIntent y QR]
```

### Pago y cita

```mermaid
stateDiagram-v2
    [*] --> CREATING
    CREATING --> PENDING: Pey crea QR y guardamos referencia
    CREATING --> FAILED: error de validación o proveedor
    PENDING --> RISK_PENDING: webhook validado y transacción persistida
    RISK_PENDING --> PAID: invariantes válidas y riesgo ALLOW
    RISK_PENDING --> REVIEW_REQUIRED: riesgo REVIEW o servicio no decide
    PENDING --> EXPIRED: vence QR
    PENDING --> CANCELLED: cancelación del intento
    PENDING --> REVIEW_REQUIRED: importe/cuenta/QR no coincide
    PAID --> REVIEW_REQUIRED: transacción nueva para QR ya consumido
    EXPIRED --> REVIEW_REQUIRED: pago tardío recibido

    state Appointment {
      [*] --> REQUESTED
      REQUESTED --> APPROVED: doctor aprueba
      APPROVED --> CONFIRMED: no requiere anticipo
      APPROVED --> PAYMENT_PENDING: política requiere anticipo
      PAYMENT_PENDING --> CONFIRMED: PaymentIntent PAID y apartado vigente
      PAYMENT_PENDING --> RELEASED: expira pago y reserva
      PAYMENT_PENDING --> PAID_REVIEW: pago llega después de liberar
      REQUESTED --> RELEASED: doctor rechaza o vence solicitud
    }
```

### Plan clínico y decisión del paciente

```mermaid
stateDiagram-v2
    [*] --> DRAFT
    DRAFT --> COMPLETED: Doctor finaliza versión
    COMPLETED --> PDF_PENDING: Emitir treatment.plan.completed
    PDF_PENDING --> DELIVERED: PDF listo y enlace seguro enviado
    DELIVERED --> ACCEPTED: Paciente acepta versión vigente
    DELIVERED --> REJECTED: Paciente rechaza versión vigente
    DELIVERED --> EXPIRED: Vence plazo de respuesta
    ACCEPTED --> SUPERSEDED: Doctor modifica el plan
    REJECTED --> SUPERSEDED: Doctor modifica el plan
    EXPIRED --> SUPERSEDED: Doctor modifica el plan
    SUPERSEDED --> DRAFT: Crear nueva versión
    ACCEPTED --> [*]
    REJECTED --> [*]
    EXPIRED --> [*]
```

Aceptar no agenda ni cobra por sí mismo: vuelve elegibles las partidas según las reglas del médico; después se elige procedimiento/horario y se sigue el flujo de aprobación y pago.

### Antes de emitir QR

- Paciente existente identificado o alta nueva completada.
- Solicitud/cita y doctor válidos; aprobaciones del doctor resueltas cuando aplican.
- Servicio fijo o cotización válida/aceptada.
- Importe de anticipo calculado en backend con regla de la clínica.
- Disponibilidad apartada y aceptación explícita del paciente.
- No existe otro intento activo para la misma cita/purpose.

### Solo webhook puede pagar

- Verificar firma del proveedor y ventana contra replay.
- Resolver PaymentIntent desde referencia interna; comprobar clinic, QR, cuenta destino y monto.
- Persistir por transacción; consumir UUID/intent una sola vez.
- Emitir evento por outbox; confirmar cita solo si el apartado continúa vigente.
- Texto del bot sale de respuesta del backend; nunca del “ya pagué” del paciente.

## Eventos y contratos del broker

El evento broker es asíncrono. Los endpoints de comando y webhooks son síncronos al recibir la solicitud, pero el procesamiento que impacta otros módulos continúa asíncronamente.

Patrón a seguir: `DomainEventPublisherPort` → outbox en la misma transacción → exchange `jclinical.domain.events` → colas durables con DLX. Los consumidores deben ser idempotentes por `eventId` y/o ID de transacción externa.

| Routing key | Estado | Emite | Recibe | Acción | Modalidad |
| --- | --- | --- | --- | --- | --- |
| `appointment.request.resolved` | Existe | `clinerya-automation` / AppointmentRequestService | Automation RequestOutcomeProcessor | Notifica al paciente la respuesta del médico; conservar como aprobación previa. | Rabbit, asíncrono |
| `appointment.scheduled` | Existe | `clinerya-agenda` | `clinerya-integrations` y Automation reminders | Sincroniza calendario y programa recordatorio; no significa que el anticipo esté pagado. | Rabbit, asíncrono |
| `appointment.confirmed` | Existe | `clinerya-agenda` | Agregar Automation como consumer de confirmación final | Enviar cita confirmada por WhatsApp; la agenda lo emite tras pago válido cuando el anticipo sea requerido. | Rabbit, asíncrono |
| `payment.registered` | Existe | `clinerya-cash` TicketService y alta idempotente de ticket online | `clinerya-accounting` | Publica el ticket CODI ya creado. Para origen online, `cashSessionId` puede ser nulo; el asiento sigue naciendo del evento Cash existente. | Rabbit, asíncrono |
| `payment.codi.confirmed` | Nuevo | `clinerya-payments` | Agenda, Cash; tablero de pagos | Agenda confirma si hold vigente; Cash crea ticket de venta CoDi y emite `payment.registered` hacia Accounting. | Rabbit/outbox, asíncrono |
| `payment.codi.expired` | Nuevo | `clinerya-payments` scheduler | Agenda y Automation | Liberar apartado cuando corresponda y ofrecer al paciente generar un nuevo intento. | Rabbit/outbox, asíncrono |
| `fraud.assessment.requested` | Nuevo | `clinerya-payments` después de persistir webhook | `clinerya-fraud` worker Python | Solicitar evaluación post-webhook; el intento queda en `RISK_PENDING` hasta recibir resultado. | Rabbit/outbox, asíncrono |
| `fraud.assessment.completed` | Nuevo | `clinerya-fraud` worker Python | `clinerya-payments` | Devolver assessmentId, score, reasonCodes y policyVersion; Payments guarda el resultado y aplica transición. | Rabbit/outbox, asíncrono |
| `payment.codi.review_required` | Nuevo | `clinerya-payments` | Clínica / revisión manual / Notifications | Alertar por alto riesgo, importe incorrecto, pago tardío o transacción adicional; nunca confirmar cita automáticamente. | Rabbit/outbox, asíncrono |
| `billing.subscription.changed` | Nuevo | `clinerya-billing` al procesar webhook Stripe | Entitlements/proyección, frontend y notificaciones | Actualizar plan y vigencia; activar o restringir funciones según política de gracia. | Rabbit/outbox, asíncrono |
| `billing.payment_failed` | Nuevo | `clinerya-billing` al procesar `invoice.payment_failed` | Billing/Notifications | Registrar mora, aplicar la gracia definida y avisar administradores del consultorio. | Rabbit/outbox, asíncrono |
| `billing.invoice.paid` | Nuevo | `clinerya-billing` al verificar webhook `invoice.paid` | `clinerya-accounting` | Registrar ingreso SaaS de Clinerya con importe, moneda, invoice y subscription IDs; deduplicar por Stripe event/invoice. No representa dinero de una clínica a terceros. | Rabbit/outbox, asíncrono |
| `treatment.plan.completed` | Nuevo | `clinerya-treatments` cuando el médico finaliza una versión | Documents / Notifications | Congelar versión y pedir la generación del PDF; conservar auditoría del autor y fecha. | Rabbit/outbox, asíncrono |
| `treatment.plan.document.ready` | Nuevo | Documents tras guardar PDF inmutable | Notifications / Automation | Enviar el PDF al correo verificado (adjunto o enlace seguro según política) y por WhatsApp un enlace temporal; nunca usar enlace público permanente. | Rabbit/outbox, asíncrono |
| `treatment.plan.responded` | Nuevo | `clinerya-treatments` al registrar aceptar/rechazar | Automation, Agenda y panel clínico | Persistir decisión por versión/canal; si acepta, permitir continuar según reglas médicas; si rechaza, no iniciar cobro por ese plan. | Rabbit/outbox, asíncrono |

### Ejemplos de payload de eventos nuevos

payment.codi.confirmed

```json
{
  "eventId": "uuid",
  "clinicId": "uuid",
  "paymentIntentId": "uuid",
  "appointmentId": "uuid",
  "patientId": "uuid",
  "doctorStaffId": "uuid",
  "amount": "750.00",
  "currency": "MXN",
  "method": "CODI",
  "provider": "PEY",
  "providerTransactionId": "pey-transaction-id",
  "providerQrId": "pey-qr-id",
  "paidAt": "2026-12-03T18:42:00"
}
```

payment.codi.expired

```json
{
  "eventId": "uuid",
  "clinicId": "uuid",
  "paymentIntentId": "uuid",
  "appointmentId": "uuid",
  "doctorStaffId": "uuid",
  "expiredAt": "2026-12-03T18:52:00",
  "reason": "QR_EXPIRED"
}
```

payment.codi.review_required

```json
{
  "eventId": "uuid",
  "clinicId": "uuid",
  "paymentIntentId": "uuid",
  "appointmentId": "uuid",
  "providerTransactionId": "pey-transaction-id",
  "amount": "750.00",
  "reasonCode": "DUPLICATE_QR_PAYMENT",
  "detectedAt": "2026-12-03T18:42:03"
}
```

fraud.assessment.requested

```json
{
  "eventId": "uuid",
  "assessmentId": "uuid",
  "stage": "POST_WEBHOOK",
  "clinicId": "uuid",
  "paymentIntentId": "uuid",
  "providerTransactionId": "pey-transaction-id",
  "amount": "750.00",
  "currency": "MXN",
  "signals": {
    "amountMatchesIntent": true,
    "destinationMatchesIntegration": true,
    "qrIsActive": true,
    "duplicateTransaction": false,
    "attemptsLast24h": 2
  }
}
```

fraud.assessment.completed

```json
{
  "eventId": "uuid",
  "assessmentId": "uuid",
  "paymentIntentId": "uuid",
  "stage": "POST_WEBHOOK",
  "decision": "ALLOW",
  "riskScore": 12,
  "reasonCodes": [],
  "policyVersion": "rules-1",
  "assessedAt": "2026-12-03T18:43:00"
}
```

billing.subscription.changed

```json
{
  "eventId": "uuid",
  "clinicId": "uuid",
  "subscriptionId": "uuid",
  "planCode": "MEDIUM",
  "status": "ACTIVE",
  "entitlementsVersion": 4,
  "effectiveAt": "2026-12-03T18:42:00",
  "stripeSubscriptionId": "sub_..."
}
```

billing.invoice.paid

```json
{
  "eventId": "uuid",
  "clinicId": "uuid",
  "subscriptionId": "uuid",
  "stripeEventId": "evt_...",
  "stripeInvoiceId": "in_...",
  "stripeCustomerId": "cus_...",
  "amountPaid": "1299.00",
  "currency": "MXN",
  "paidAt": "2026-12-03T18:42:00"
}
```

treatment.plan.completed

```json
{
  "eventId": "uuid",
  "clinicId": "uuid",
  "treatmentPlanId": "quotation-uuid",
  "patientId": "uuid",
  "doctorStaffId": "uuid",
  "version": 3,
  "completedAt": "2026-12-03T18:42:00"
}
```

treatment.plan.document.ready

```json
{
  "eventId": "uuid",
  "clinicId": "uuid",
  "treatmentPlanId": "quotation-uuid",
  "patientId": "uuid",
  "version": 3,
  "documentId": "uuid",
  "checksum": "sha256:...",
  "readyAt": "2026-12-03T18:43:00"
}
```

treatment.plan.responded

```json
{
  "eventId": "uuid",
  "clinicId": "uuid",
  "treatmentPlanId": "quotation-uuid",
  "patientId": "uuid",
  "version": 3,
  "decision": "ACCEPTED",
  "channel": "WHATSAPP",
  "respondedAt": "2026-12-03T19:02:00"
}
```

Los ejemplos son contratos propuestos, no payloads que ya existan. Mantenerlos sin nombre/teléfono del paciente, tratamientos, dientes ni claves; el documento clínico se consulta mediante canal autenticado y link expirable. Definir DLQ y reintentos con la convención del módulo consumidor.

## Diagramas de secuencia

Cada secuencia marca qué se resuelve en línea y qué viaja por eventos. Las cajas actuales se conservan; los módulos nuevos se señalan por nombre propuesto.

### A. Solicitud, aprobación clínica y generación del QR

```mermaid
sequenceDiagram
    actor Patient
    participant WhatsApp
    participant Automation
    participant Treatments
    participant Agenda
    actor Doctor
    participant Payments
    participant Fraud
    participant Pey
    Patient->>WhatsApp: Solicita cita / consulta su plan
    WhatsApp->>Automation: Entrega mensaje
    Automation->>Automation: Identifica paciente o completa alta nueva
    Automation->>Treatments: Consulta plan/cotización autorizada
    Treatments-->>Automation: Version, partidas, orden y precio
    Automation->>Agenda: Consulta política de autoreserva y aparta cupo
    alt Servicio preautorizado y autorreserva habilitada por clínica
      Agenda-->>Automation: appointmentId y holdId (reserva automática)
    else Requiere aprobación de cita
      Agenda-->>Automation: requestId y holdId
      Automation-->>Doctor: Notifica solicitud de cita
      Doctor->>Agenda: Aprueba cita o propone alternativa
      Agenda-->>Automation: appointment.request.resolved (evento async)
    end
    Automation-->>Doctor: Solicita aprobación médica del cobro
    Doctor->>Payments: Aprueba solicitud de cobro (comando sync autenticado)
    Payments-->>Automation: chargeApprovalId
    Automation->>Payments: CreatePaymentIntent (comando sync con chargeApprovalId)
    Payments->>Payments: Valida plan, precio, hold, permiso e invariantes duras
    Payments->>Fraud: POST evaluación PRE_QR (HTTP sync)
    Fraud-->>Payments: ALLOW, REVIEW o BLOCK + motivos/policyVersion
    Payments->>Pey: Crea QR solo con ALLOW (HTTPS sync)
    Pey-->>Payments: qrId, qrString, expiresAt
    Payments-->>Automation: paymentIntentId, monto, QR y vencimiento
    Automation-->>Patient: Muestra total, anticipo y QR
```

### B. Webhook, riesgo asíncrono y confirmación o revisión

```mermaid
sequenceDiagram
    actor Patient
    participant Bank
    participant Pey
    participant Payments
    participant DB as Payments DB
    participant Outbox
    participant Broker as RabbitMQ
    participant Fraud as Python fraud worker
    participant Agenda
    participant Automation
    participant Cash
    participant Accounting
    Patient->>Bank: Escanea y autoriza QR
    Bank->>Pey: Liquida transferencia
    Pey->>Payments: Webhook firmado
    Payments->>Payments: Verifica firma, cuenta, QR, monto e idempotencia
    Payments->>DB: Guarda transacción RECEIVED e intent RISK_PENDING
    Payments->>Outbox: Persiste fraud.assessment.requested
    Payments-->>Pey: HTTP 200 después de guardar durablemente
    Outbox-->>Broker: Publica evento (async)
    Broker-->>Fraud: Entrega evaluación de transacción
    Fraud->>Fraud: Calcula score y reasonCodes
    Fraud-->>Broker: Publica fraud.assessment.completed (async)
    Broker-->>Payments: Entrega resultado idempotente
    Payments->>DB: Guarda assessment y decide estado final
    alt Decisión ALLOW y checks duros válidos
      Payments->>Outbox: Guarda PAID + payment.codi.confirmed
      Outbox-->>Broker: Publica confirmación (async)
      Broker-->>Agenda: Confirma solo si hold vigente
      Agenda-->>Broker: appointment.confirmed
      Broker-->>Automation: Envía confirmación/comprobante
      Broker-->>Cash: Crea ticket CODI de venta diaria
      Cash->>Cash: Idempotencia por PaymentIntent, doctor y método CODI
      Cash-->>Broker: Publica payment.registered (cashSessionId nulo)
      Broker-->>Accounting: Registra asiento desde el evento de Cash
    else REVIEW o riesgo alto
      Payments->>Outbox: Guarda REVIEW_REQUIRED + payment.codi.review_required
      Outbox-->>Broker: Publica revisión (async)
      Broker-->>Automation: No afirmar que la cita está confirmada
      Note over Payments,Cash: Clínica revisa el caso con el paciente. Pey no ofrece reembolso por API.
    end
```

### C. QR vencido o segundo pago para el mismo QR

```mermaid
sequenceDiagram
    participant Expirer
    participant Payments
    participant Pey
    participant Broker as RabbitMQ
    participant Agenda
    participant Automation
    participant Risk
    Expirer->>Payments: Busca intentos pendientes vencidos
    Payments->>Payments: Cambia PENDING a EXPIRED una sola vez
    Payments-->>Broker: Publica payment.codi.expired por outbox
    Broker-->>Agenda: Libera hold vigente (async)
    Broker-->>Automation: Notifica vencimiento y opción de reintento (async)
    Pey->>Payments: Webhook de transacción nueva para QR ya pagado
    Payments->>Payments: Guarda transacción y detecta pago adicional
    Payments-->>Broker: Publica payment.codi.review_required por outbox
    Broker-->>Risk: Abre revisión/conciliación (async)
    Note over Agenda,Automation: No confirma otra cita ni reutiliza la intención de pago
```

### D. Alta/cambio de suscripción SaaS y asiento contable

```mermaid
sequenceDiagram
    actor Admin
    participant UI as Frontend
    participant Billing
    participant Stripe
    participant DB as Subscription store
    participant Broker as RabbitMQ
    participant Entitlements
    participant Accounting
    Admin->>UI: Elige plan
    UI->>Billing: POST checkout con planCode
    Billing->>Billing: Resuelve priceId del catálogo servidor
    Billing->>Stripe: Crea Checkout Session
    Stripe-->>Billing: sessionId y checkoutUrl
    Billing-->>UI: checkoutUrl y estado pendiente
    UI-->>Admin: Redirige a Stripe Checkout
    Stripe->>Billing: Webhook checkout.session.completed
    Billing->>Billing: Verifica firma y vincula Checkout Session
    Stripe->>Billing: Webhook invoice.paid
    Billing->>Billing: Verifica firma e invoice.paid confirma el ingreso
    Billing->>DB: Guarda estado de suscripción e invoice.paid + outbox
    Billing-->>Stripe: HTTP 200 tras persistencia duradera
    DB-->>Broker: Publica billing.subscription.changed (async)
    DB-->>Broker: Publica billing.invoice.paid (async)
    Broker-->>Entitlements: Actualiza plan y permisos
    Broker-->>Accounting: Registra ingreso de suscripción Clinerya
    Entitlements-->>UI: Devuelve permisos en la siguiente consulta
```

### E. Falla de renovación y estado de plan

```mermaid
sequenceDiagram
    participant Stripe
    participant Bill as Billing
    participant DB as Suscripción
    participant MQ as RabbitMQ
    participant Ent as Entitlements
    participant Notify as Notifications
    actor Admin as Admin del consultorio
    Stripe->>Bill: invoice.payment_failed firmado
    Bill->>Bill: Validar firma y stripeEventId
    Bill->>DB: Marcar PAST_DUE y calcular gracia
    Bill->>MQ: billing.payment_failed (outbox, async)
    MQ->>Notify: Avisar al administrador
    Notify-->>Admin: Requiere actualizar medio de pago
    Ent->>DB: Consultar status/graceEndsAt (sync al autorizar)
    Ent-->>UI: Mantener o limitar feature según política
```

### F. Consulta de cobros por doctor

```mermaid
sequenceDiagram
    actor Admin
    participant UI as Dashboard
    participant Pay as Payments query
    participant DB as PaymentIntent y transacciones
    participant Agenda
    Admin->>UI: Filtra periodo/doctor
    UI->>Pay: GET summary?doctorId&from&to
    Pay->>Pay: Verificar acceso y clinicId del usuario
    Pay->>DB: Agregar transacciones confirmadas por doctor
    DB-->>Pay: Totales y filas por cita
    Pay-->>UI: Cobros confirmados, pendientes y revisión
    UI-->>Admin: Tabla/exportación
```

### G. Médico finaliza plan, Clinerya genera PDF y lo entrega

```mermaid
sequenceDiagram
    actor Doctor
    participant Treatments
    participant Broker as RabbitMQ
    participant Documents
    participant Storage
    participant Notify as Notifications
    participant Email
    participant WhatsApp
    actor Patient
    Doctor->>Treatments: Finaliza versión N del plan
    Treatments->>Treatments: Congela partidas, orden, precios y vigencia
    Treatments-->>Broker: treatment.plan.completed (outbox, async)
    Broker-->>Documents: Solicita PDF de versión N
    Documents->>Storage: Guarda PDF inmutable y checksum
    Documents-->>Broker: treatment.plan.document.ready (outbox, async)
    Broker-->>Notify: Entrega documento disponible
    Notify->>Email: Envía PDF adjunto o enlace seguro según consentimiento
    Notify->>WhatsApp: Envía aviso y enlace seguro con vencimiento
    Email-->>Patient: Notifica plan listo
    WhatsApp-->>Patient: Notifica plan listo
```

### H. Consulta y aceptación/rechazo desde WhatsApp o correo

```mermaid
sequenceDiagram
    actor Patient
    participant WhatsApp
    participant Email
    participant Automation
    participant Web as Patient Web
    participant Treatments
    participant Broker as RabbitMQ
    participant Agenda
    alt Consulta por WhatsApp
      Patient->>WhatsApp: Pregunta por su plan de tratamiento
      WhatsApp->>Automation: Mensaje entrante
      Automation->>Treatments: Consulta plan del paciente identificado
      Treatments-->>Automation: Versión, tratamientos, piezas, orden, precio y estado
      Automation-->>Patient: Resume plan y pregunta aceptar o rechazar
      Patient->>WhatsApp: Responde explícitamente aceptar/rechazar
      WhatsApp->>Automation: Entrega decisión vinculada a conversación
      Automation->>Treatments: Registra decisión con planVersion
    else Respuesta desde correo
      Patient->>Email: Abre enlace con token de un solo uso
      Email->>Web: Solicita documento/respuesta segura
      Web->>Treatments: Valida token, paciente, versión y vigencia
      Treatments-->>Web: Devuelve PDF y botones aceptar/rechazar
      Patient->>Web: Confirma decisión
      Web->>Treatments: Registra decisión con token y planVersion
    end
    Treatments->>Treatments: Guarda decisión, canal, fecha y versión
    Treatments-->>Broker: treatment.plan.responded (outbox, async)
    Broker-->>Automation: Notifica resultado para confirmación al paciente
    Broker-->>Agenda: Habilita agendar partidas solo si aceptada y reglas médicas lo permiten
```

## Endpoints y JSON

Rutas propuestas; ninguna de las rutas nuevas existe hoy. Dentro del monolito, crear PaymentIntent puede ser un puerto/caso de uso síncrono en vez de HTTP interno.

### 1. Configurar credencial Pey por clínica

Requiere permiso de administrar integraciones. Guardar clave cifrada; nunca incluirla en respuesta, log, evento o navegador. La clínica configura su cuenta destino en el flujo autorizado de Pey.

PUT /api/v1/clinics/{clinicId}/integrations/pey

```json
{
  "apiKey": "PEY_API_KEY",
  "bankAccountId": "pey-bank-account-id"
}
```

Respuesta 200 (sin secreto)

```json
{
  "clinicId": "uuid",
  "provider": "PEY",
  "connectionStatus": "PENDING_TEST",
  "maskedCredential": "••••••••7a21",
  "lastTestAt": null
}
```

### 2. Aprobar solicitud de cobro por el doctor

Agenda registra la decisión del doctor autenticado, ligada a la cita y a la versión vigente del tratamiento/cotización. Este comando síncrono no genera QR; Payments exige el identificador aprobado y vigente antes de crear el intento.

POST /api/v1/clinics/{clinicId}/appointments/{appointmentId}/charge-approvals

```json
{
  "decision": "APPROVE",
  "quotationId": "uuid",
  "treatmentPlanVersionId": "uuid",
  "idempotencyKey": "uuid"
}
```

Respuesta 201

```json
{
  "chargeApprovalId": "uuid",
  "appointmentId": "uuid",
  "doctorStaffId": "uuid",
  "decision": "APPROVED",
  "approvedAt": "2026-12-03T18:30:00-06:00",
  "expiresAt": "2026-12-03T19:00:00-06:00"
}
```

### 3. Crear intento de anticipo y devolver QR

No recibir el monto del chatbot/frontend como autoridad. Requiere un `chargeApprovalId` emitido por Agenda tras aprobación autenticada del doctor. Payments resuelve la cita, cotización aprobada, política del consultorio, doctor y regla de depósito. Si el servicio tiene precio variable sin cotización válida, responde conflicto y no emite QR.

POST /api/v1/clinics/{clinicId}/appointments/{appointmentId}/payment-intents

```json
{
  "purpose": "APPOINTMENT_DEPOSIT",
  "chargeApprovalId": "uuid-de-aprobacion-de-agenda",
  "idempotencyKey": "uuid"
}
```

Respuesta 201

```json
{
  "paymentIntentId": "uuid",
  "appointmentId": "uuid",
  "status": "PENDING",
  "amount": "750.00",
  "currency": "MXN",
  "provider": "PEY",
  "qr": {
    "format": "CODI",
    "value": "qrString-de-pey"
  },
  "expiresAt": "2026-12-03T19:00:00-06:00"
}
```

Solicitud del adaptador a Pey (ejemplo)

```json
{
  "amount": 750.00,
  "concept": "Anticipo consulta",
  "expiration": 600,
  "numRef": "3812047",
  "metadata": {
    "clineryaPaymentId": "uuid",
    "appointmentId": "uuid"
  }
}
```

La referencia visible de CoDi es numérica y corta; el UUID se conserva como metadata/mapeo interno, nunca se altera el QR. El QR tiene vencimiento; configurar mínimo compatible con Pey y el hold de agenda.

### 4. Webhook Pey de pago recibido

Endpoint público HTTPS. Validar firma Standard Webhooks sobre el cuerpo crudo, timestamp/replay y credencial dueña. Guardar inbox/idempotencia antes de responder; el downstream va por outbox.

POST /api/v1/public/webhooks/pey · encabezados de firma

```text
webhook-id: wh_...
webhook-timestamp: 1796320800
webhook-signature: v1,...
```

Body reducido según el evento CoDi QR de Pey

```json
{
  "type": "codi.qr.payment_received",
  "amount": 750.00,
  "apiKeyId": "pey-key-id",
  "bankAccountId": "pey-bank-account-id",
  "codiQrId": "pey-qr-id",
  "transactionId": "pey-transaction-id",
  "numRef": "3812047",
  "datePaid": 1796320800,
  "metadata": {
    "externalMetadata": {
      "clineryaPaymentId": "uuid",
      "appointmentId": "uuid"
    }
  }
}
```

Respuesta

```text
HTTP 200
{ "received": true }
```

Si firma inválida: 401/400 sin cambiar estados. Si ya se procesó ese webhook/transacción: 200 idempotente. Si llega un transactionId diferente para el mismo QR: persistir y abrir revisión; no confirmar otra vez.

### 5. Crear Checkout para plan de Clinerya

Stripe price/product IDs se resuelven en backend por `planCode`; no aceptar precio ni plan arbitrario enviado por el cliente.

POST /api/v1/clinics/{clinicId}/subscriptions/checkout

```json
{
  "planCode": "MEDIUM",
  "successUrl": "https://app.clinerya.mx/billing/success",
  "cancelUrl": "https://app.clinerya.mx/billing/cancel"
}
```

Respuesta 201

```json
{
  "subscriptionId": "uuid",
  "status": "PENDING_CHECKOUT",
  "checkoutUrl": "https://checkout.stripe.com/...",
  "stripeSessionId": "cs_..."
}
```

### 6. Webhook Stripe y normalización interna

Endpoint público distinto del webhook de Pey; validar firma Stripe y deduplicar por `event.id`. Stripe recomienda ejecutar fulfillment por webhook y no confiar solo en el retorno del navegador.

POST /api/v1/public/webhooks/stripe · forma reducida

```json
{
  "id": "evt_...",
  "type": "invoice.paid",
  "data": {
    "object": {
      "id": "in_...",
      "customer": "cus_...",
      "subscription": "sub_...",
      "status": "paid"
    }
  }
}
```

Mapear como mínimo `checkout.session.completed`, `invoice.paid`, `invoice.payment_failed`, `customer.subscription.updated` y `customer.subscription.deleted` a una máquina de estados interna. Confirmar el set final de eventos al configurar Stripe.

### 7. Consulta de permisos y tablero por doctor

GET /api/v1/clinics/{clinicId}/entitlements

```json
{
  "planCode": "MEDIUM",
  "subscriptionStatus": "ACTIVE",
  "features": {
    "whatsappAssistant": true,
    "codiPayments": true,
    "maxDoctors": 10,
    "maxLocations": 2
  },
  "validThrough": "2027-01-03T00:00:00-06:00"
}
```

GET /api/v1/clinics/{clinicId}/payments/summary?from=2026-12-01&to=2026-12-31&doctorId={uuid}

```json
{
  "clinicId": "uuid",
  "currency": "MXN",
  "from": "2026-12-01",
  "to": "2026-12-31",
  "confirmedTotal": "15250.00",
  "pendingTotal": "750.00",
  "reviewCount": 1,
  "byDoctor": [
    {
      "doctorStaffId": "uuid",
      "confirmedPayments": 14,
      "confirmedTotal": "15250.00"
    }
  ]
}
```

### 8. Consultar plan de tratamiento del paciente

La llamada del agente es interna/autorizada y usa patientId resuelto por el flujo existente de WhatsApp. Para un número ligado a varias fichas, Automation debe pedir selección antes de consultar. No se busca por teléfono libre ni se revela expediente a terceros.

GET /api/v1/clinics/{clinicId}/patients/{patientId}/treatment-plans?status=COMPLETED

```json
{
  "items": [
    {
      "treatmentPlanId": "quotation-uuid",
      "version": 3,
      "status": "AWAITING_PATIENT_DECISION",
      "doctorName": "Dra. Ejemplo",
      "completedAt": "2026-12-03T18:42:00-06:00",
      "validUntil": "2027-01-03T23:59:00-06:00",
      "patientDecision": null,
      "items": [
        {
          "catalogItemId": "uuid",
          "displayName": "Resina",
          "toothNumberFdi": 14,
          "sequence": 1,
          "patientChoiceAllowed": false,
          "price": "1200.00",
          "currency": "MXN"
        }
      ],
      "document": {
        "status": "READY",
        "secureUrl": "https://app.clinerya.mx/plan/secure-token",
        "expiresAt": "2026-12-03T19:42:00-06:00"
      }
    }
  ]
}
```

### 9. Finalizar plan y registrar decisión del paciente

PATCH /api/v1/clinics/{clinicId}/treatment-plans/{treatmentPlanId}/complete

```json
{
  "expectedVersion": 3,
  "validUntil": "2027-01-03T23:59:00-06:00"
}
```

El médico finaliza en servidor; la respuesta se persiste y emite `treatment.plan.completed`. El PDF se genera asíncronamente y no se afirma enviado hasta recibir `treatment.plan.document.ready`. Se envía a correo validado como adjunto o enlace seguro según consentimiento; por WhatsApp se envía enlace temporal.

POST /api/v1/clinics/{clinicId}/treatment-plans/{treatmentPlanId}/responses · WhatsApp autenticado

```json
{
  "version": 3,
  "decision": "ACCEPTED",
  "channel": "WHATSAPP",
  "conversationId": "uuid",
  "confirmationMessageId": "provider-message-id"
}
```

POST /api/v1/public/treatment-plan-responses · desde enlace de correo

```json
{
  "token": "single-use-signed-token",
  "version": 3,
  "decision": "REJECTED"
}
```

Respuesta 200: `treatmentPlanId`, `version`, decisión registrada y fecha. Rechazar token vencido/reutilizado y conflicto de versión; cambio clínico posterior crea nueva versión y requiere nueva decisión.

### 10. Evaluación antifraude síncrona previa al QR

Endpoint privado de `clinerya-fraud`; no público y no accesible desde el chatbot. Payments llama solo después de sus validaciones deterministas. El servicio no recibe secretos Pey, PII en claro ni expediente clínico.

POST /internal/v1/fraud-assessments · service-to-service

```json
{
  "assessmentId": "uuid",
  "stage": "PRE_QR",
  "clinicId": "uuid",
  "paymentIntentId": "uuid",
  "amount": "750.00",
  "currency": "MXN",
  "signals": {
    "attemptsLast24h": 2,
    "amountMatchesApprovedQuote": true,
    "destinationMatchesClinic": true,
    "subjectToken": "hmac-pseudonym"
  }
}
```

Respuesta 200

```json
{
  "assessmentId": "uuid",
  "decision": "ALLOW",
  "riskScore": 12,
  "reasonCodes": [],
  "policyVersion": "rules-1",
  "assessedAt": "2026-12-03T18:40:00Z"
}
```

`ALLOW` permite seguir; `REVIEW` pausa y deriva a revisión; `BLOCK` no crea el QR. Timeout/error: cerrar sin generar QR y dejar reintento/revisión explícita; nunca fallar abierto.

## Controles, fraude y privacidad de datos

La decisión de permitir el cobro es lógica determinista y auditable; no es una decisión del modelo generativo.

### Controles antes de crear QR

- Una sola intención activa por cita y finalidad; idempotency key única.
- Clínica con plan activo y capacidad `codiPayments` habilitada.
- API key Pey válida, asociada a la clínica/cuenta destino permitida.
- Precio desde catálogo fijo o cotización válida; guardar snapshot de regla y monto.
- Límites por clínica, teléfono y ventana; tasa de intentos y cambios de monto.
- Python devuelve ALLOW/REVIEW/BLOCK y motivos; si el servicio falla o hay REVIEW/BLOCK, no se crea QR.
- Hard checks de cuenta, monto, QR, firma e idempotencia permanecen en Payments; score no certifica pago.

### Validación al recibir webhook

- Firma y timestamp del proveedor; dedupe por webhook ID y `transactionId`.
- Comparar QR, API key/cuenta destino, clinicId, importe y moneda.
- Actualizar por transición condicional desde `PENDING`, nunca por upsert ciego.
- Pago adicional, tardío o con monto distinto pasa a `REVIEW_REQUIRED`.
- Consumidores del broker verifican `eventId` antes de cualquier efecto.
- No guardar cuerpo de webhook con datos no necesarios; auditar IDs y decisiones.
- Post-webhook: mantener RISK_PENDING hasta resultado; ALLOW confirma, REVIEW deriva a conciliación, nunca “deshace” el dinero recibido.

### Guardas del chatbot

- Paciente nuevo: ejecutar registro/consentimiento existente; puede agendar primera valoración.
- Varias fichas ligadas al celular: pedir selección antes de usar datos de una ficha.
- El doctor/cotización autoriza procedimientos; el paciente no cambia la secuencia por prompt.
- El chatbot no envía importe; el backend lo devuelve junto con el QR.
- La tool de crear pago solo aparece tras cumplir todas las guardas.
- Confirmación oficial se redacta desde evento de agenda/pago, no desde texto libre.

### Minimización de datos

- Metadata Pey: UUID de pago/cita; nunca nombre, celular, diagnóstico ni procedimiento clínico.
- Eventos: IDs de referencia, doctorId, monto, estado y tiempo; sin transcripción WhatsApp. Para frecuencia, usar subjectToken HMAC y no el celular en claro.
- Python stateless sin acceso directo a DB/secretos; guardar score, policyVersion y reasonCodes en el módulo Payments.
- Claves API: cifradas con el patrón existente; máscaras en vistas; nunca en broker/log.
- El celular sirve como contacto/búsqueda; no es autenticación suficiente para revelar expediente.
- Separar comprobante operativo de pago del CFDI/facturación del consultorio.

**Planes clínicos:** el PDF representa una versión inmutable de lo que el médico cerró. Si edita tratamientos, orden o precio después del envío, crear nueva versión, invalidar enlaces/respuestas anteriores y pedir una decisión nueva. Registrar paciente, versión, decisión, canal y hora.

**Riesgo de conciliación:** CoDi liquida a la cuenta destino y no permite que Pey revierta un pago ya liquidado. Definir quién puede devolverlo y cómo se atiende un pago duplicado/tardío antes de cobrar pacientes reales.

## Plan de entrega por tres frentes

Los tres frentes avanzan en paralelo dentro de tres sprints cortos y coordinados. La entrega de funcionalidad, integración y aceptación es el 11 de diciembre de 2026; el 12 de diciembre queda reservado para despliegue.

**Calendario común:** Sprint 1 · 3–5 dic (cimientos/contratos) · Sprint 2 · 6–8 dic (flujos verticales) · Sprint 3 · 9–11 dic (integración, aceptación y readiness). En Jira los sprints están en el board de CLINYA. Los responsables son sugeridos, no asignaciones confirmadas.

### Frente 1 · Planes de Clinerya e integración con Stripe

Épica Jira: [CLINYA-1](https://juliocuellar.atlassian.net/browse/CLINYA-1) · Responsable sugerido: Dev A (usuario).

**Sprint 1 · 3–5 dic · CLINYA-4** Catálogo y contrato Billing

- Definir planes, precios, límites y entitlements para clínicas pequeña, mediana y grande; dejar grupos médicos fuera de esta entrega.
- Fijar política configurable de periodo de gracia y acción ante mora.
- Documentar mapeo plan → features/limits y contratos de Checkout, invoice/subscription y `billing.invoice.paid`.

**Salida:** catálogo y permisos revisados; contrato con Accounting permite trabajo con mocks.

[Abrir CLINYA-4](https://juliocuellar.atlassian.net/browse/CLINYA-4)

**Sprint 2 · 6–8 dic · CLINYA-5** Checkout, suscripción y permisos

- Implementar Stripe Checkout y persistencia de suscripciones e invoices.
- Validar firma/idempotencia de webhooks de Stripe; el redirect no activa el plan.
- Aplicar entitlements y acción de mora con la gracia configurada.

**Salida:** pago verificado activa permisos una sola vez; mora aplica la política.

[Abrir CLINYA-5](https://juliocuellar.atlassian.net/browse/CLINYA-5)

**Sprint 3 · 9–11 dic · CLINYA-6** Accounting y aceptación end-to-end

- Emitir `billing.invoice.paid` y registrar recibo/asiento de ingresos SaaS en Accounting.
- Conciliar Stripe, permisos y métricas de suscripción sin mezclarlos con ventas CoDi.
- Demostrar plan → Checkout → webhook → entitlements → Accounting.

**Salida:** flujo idempotente y listo para entrega del 11-dic.

[Abrir CLINYA-6](https://juliocuellar.atlassian.net/browse/CLINYA-6)

### Frente 2 · API Pey, chatbot y módulos conectados

Épica Jira: [CLINYA-2](https://juliocuellar.atlassian.net/browse/CLINYA-2) · Responsable sugerido: Dev B con colaboración de Dev C para Agenda, Treatments y Automation.

**Sprint 1 · 3–5 dic · CLINYA-7** Estados, contratos y políticas clínicas

- Revisar la rama de Automatización agéntica y documentar las herramientas existentes.
- Congelar estados/eventos y JSON de doctor → aprobación del cobro → CreatePaymentIntent con `chargeApprovalId`.
- Definir la API key/cuenta Pey por clínica, anticipo/hold configurables, UUID, idempotencia y migrations V76–V81 por módulo dueño.
- Conservar registro/consentimiento existente para pacientes nuevos y ruta configurable de autorreserva preautorizada.

**Salida:** contratos revisados; el LLM no calcula montos ni transiciona pagos/citas.

[Abrir CLINYA-7](https://juliocuellar.atlassian.net/browse/CLINYA-7)

**Sprint 2 · 6–8 dic · CLINYA-8** Agendamiento, tratamiento y QR

- Conectar chatbot con Treatments, catálogo/cotización y Agenda.
- Permitir consulta de plan versionado y aceptar/rechazar por WhatsApp o correo; habilitar PDF entregable.
- Implementar aprobación médica del cobro, API Pey cifrada y creación de PaymentIntent/QR.
- Mostrar precio calculado en servidor, anticipo y vigencia del QR.

**Salida:** no se muestra QR sin aprobación médica, hold y política antifraude ALLOW.

[Abrir CLINYA-8](https://juliocuellar.atlassian.net/browse/CLINYA-8)

**Sprint 3 · 9–11 dic · CLINYA-9** Confirmación, ticket Cash y comunicación

- Verificar webhook Pey y confirmar la cita únicamente con pago y hold vigentes.
- Crear ticket CODI único en Cash, visible en ventas diarias y atribuido a clínica, doctor, cita y PaymentIntent.
- Cash emite `payment.registered` hacia Accounting; notificar confirmación y comprobante.
- Mandar duplicados/pagos tardíos a revisión de la clínica; no ofrecer reembolso por API.

**Salida:** webhook repetido no duplica cita, ticket ni asiento; flujo end-to-end aceptado el 11-dic.

[Abrir CLINYA-9](https://juliocuellar.atlassian.net/browse/CLINYA-9)

### Frente 3 · Detección antifraude con Python

Épica Jira: [CLINYA-3](https://juliocuellar.atlassian.net/browse/CLINYA-3) · Responsable sugerido: Dev C con coordinación de Dev B/Payments.

**Sprint 1 · 3–5 dic · CLINYA-10** Contrato y servicio privado

- Definir contrato versionado, señales, reason codes y policyVersion.
- Crear interfaz privada service-to-service; Python sin acceso a DB ni credenciales Pey.
- Definir PRE_QR síncrono, POST_WEBHOOK asíncrono y pseudónimo HMAC minimizado.

**Salida:** ALLOW/REVIEW/BLOCK documentado; timeout y error PRE_QR son fail-closed.

[Abrir CLINYA-10](https://juliocuellar.atlassian.net/browse/CLINYA-10)

**Sprint 2 · 6–8 dic · CLINYA-11** Evaluaciones PRE_QR y worker asíncrono

- Implementar servicio Python interno y señales/reglas iniciales.
- Integrar evaluación PRE_QR antes de pedir QR; solo ALLOW continúa.
- Consumir `fraud.assessment.requested` y publicar `fraud.assessment.completed` para la fase de webhook.

**Salida:** el webhook se persiste antes de responder; Payments conserva `RISK_PENDING` hasta decisión.

[Abrir CLINYA-11](https://juliocuellar.atlassian.net/browse/CLINYA-11)

**Sprint 3 · 9–11 dic · CLINYA-12** Resiliencia y calibración

- Agregar retry/backoff, DLQ y replay seguro; resultados idempotentes.
- Completar revisión humana para pagos duplicados/tardíos y monitoreo de scores, latencia, falsos positivos y volumen en revisión.
- Validar que el servicio caído nunca cause fail-open ni confirme una cita.

**Salida:** pruebas integradas y criterios de readiness cumplidos antes del 11-dic.

[Abrir CLINYA-12](https://juliocuellar.atlassian.net/browse/CLINYA-12)

**12 de diciembre · Despliegue**

### Ventana exclusiva para despliegue

- Confirmar checklist firmado del 11-dic y configurar secretos/credenciales productivas por clínica.
- Aplicar migraciones aprobadas y verificar listeners/webhooks, permisos Stripe, cuenta destino Pey y acceso privado al servicio Python.
- Ejecutar smoke tests de Stripe y CoDi con datos/cuenta de prueba autorizados, Cash → Accounting, notificaciones y rollback/monitoreo.

**Condición de entrada:** los tres frentes entregados y aceptados antes de cerrar el 11-dic; el día 12 no se reserva para completar funcionalidades pendientes.

### Dependencias para trabajar en paralelo

| Frente | Depende de | Bloqueo que se debe resolver temprano |
| --- | --- | --- |
| Planes y Stripe | Catálogo, precios, entitlements y eventos. | Precios/feature limits y cuentas contables de ingresos SaaS. |
| Pey y chatbot | Contrato de Payments, estados de Agenda y aprobación médica. | Acceso Pey, expiración QR/hold, herramientas actuales del chatbot y ownership del ticket Cash. |
| Python antifraude | Contrato Payments, señales anonimizadas y broker. | Timeout/ruta de revisión, políticas iniciales y credencial service-to-service. |

**Fecha de entrega:** los tres frentes deben cerrar criterios de aceptación, integración y demo el 11 de diciembre. El 12 se usa para desplegar lo ya aceptado.

## Decisiones confirmadas por Clinerya

Estas respuestas quedan incorporadas como políticas iniciales del diseño. Los valores que la clínica debe elegir se administran en configuración tenant.

**1. Cuenta Pey**
Una cuenta y credencial por clínica. Grupos médicos quedan fuera del alcance actual.

**2. Autorreserva y aprobación**
Cada clínica puede habilitar autorreserva únicamente para servicios preautorizados. La autorreserva no elimina la aprobación médica de la solicitud de cobro antes de emitir el QR.

**3. Anticipo**
Configurable por clínica: modo de cálculo y valor se almacenan en `clinic_payment_policies`; Payments calcula el monto, nunca el chatbot.

**4. Apartado y vencimiento**
La clínica decide cuánto dura el hold. La expiración del QR debe caber dentro del hold y respetar el mínimo del proveedor.

**5. Duplicados/reembolsos**
El paciente los consulta con la clínica. Pey no ofrece mecanismo de reembolso por API; Clinerya no promete ni ejecuta devoluciones automáticas. Duplicados/tardíos quedan para conciliación clínica.

**6. Orden de tratamientos**
Configurable por clínica: el paciente puede elegir entre partidas preautorizadas o debe respetar la secuencia del doctor. La configuración se congela en cada versión del plan.

**7. Suscripción vencida**
Periodo de gracia y acción ante mora configurables por clínica; las acciones y permisos se aplican en Billing.

**8. Registro de venta**
Cada pago CoDi confirmado crea ticket en Cash para que aparezca en ventas del día. Cash publica el `payment.registered` existente hacia Accounting. La venta Stripe de suscripción sigue su evento separado.

### Riesgos y mitigación

| Riesgo | Impacto | Mitigación del plan |
| --- | --- | --- |
| Webhook repetido o fuera de orden | Confirmación duplicada o asiento duplicado | Inbox idempotente, transacción DB + outbox, clave por provider transaction ID y consumers idempotentes. |
| Pago confirmado después de vencer el apartado | Pago recibido pero horario ya ocupado | Estado REVIEW_REQUIRED; nunca forzar confirmación; operación de reacomodo/devolución. |
| Precio variable tratado como precio fijo | Cobro indebido | Crear intent solo con precio fijo vigente o cotización válida aceptada. |
| QR pagado dos veces | Cobro excedente | Un PaymentIntent por operación; QR con vencimiento; registrar cada transactionId; bloquear efectos repetidos y abrir revisión. |
| Ticket CoDi duplicado o fuera del turno | Venta duplicada o ausente en el corte diario | Unique external_payment_intent_id; origen ONLINE_CODI fuera de sesión física; deduplicar payment.registered. |
| Clave Pey filtrada o usada en otra clínica | Desvío de pagos | Cifrado, permisos, máscara, auditoría de cambio, no exponer al LLM/log/broker y prueba de cuenta destino. |
| Stripe redirect usado como comprobante | Plan activado sin pago real | Activar solo desde webhook firmado/deduplicado y verificar estado en Stripe si hay discrepancia. |
| Python antifraude no disponible | QR emitido sin evaluación o pago atascado | Fail-closed para PRE_QR; POST_WEBHOOK persiste y reintenta desde broker, sin confirmar cita hasta una decisión. |
| Modelo/reglas con falsos positivos | Paciente legítimo enviado a revisión | Motivos explicables, override humano, medición por canal y versionado de policy/modelo. |
| Entitlement desactualizado | Función bloqueada o uso no pagado | Checar permiso síncrono para acciones críticas; broker actualiza proyecciones y pantallas, no es la única autoridad. |

### Criterios de aceptación del plan

- Paciente nuevo puede completar alta existente y solicitar primera cita sin un paso de verificación de expediente.
- Stripe invoice.paid llega a Accounting una sola vez y no activa el plan por redirect del navegador.
- Una cita solo expone acción de cobro después de las guardas clínicas, de precio y de agenda.
- El monto no lo aporta el modelo ni el navegador; se deriva del catálogo/cotización.
- El webhook se responde tras persistencia; solo Payments, después de hard checks y ALLOW antifraude, confirma como máximo un intento/cita elegible.
- Un payment.codi.confirmed crea como máximo un ticket CODI en Cash y ese ticket llega a Accounting vía payment.registered.
- Cuenta Pey, anticipo, autorreserva, hold, reglas de selección y mora respetan el ámbito configurable por clínica acordado.
- Pagos adicionales, tardíos o inconsistentes quedan visibles para conciliación manual.
- El tablero atribuye cobros confirmados a clinic y doctor a través de la cita.
- Suscripción Stripe y pagos CoDi de pacientes usan estados, claves y reportes separados; ambos concilian con Accounting mediante eventos distintos.
- El médico finaliza un plan versionado; se genera y entrega PDF por correo/WhatsApp.
- El paciente puede consultar y aceptar/rechazar una versión por WhatsApp o correo con identidad, versión y auditoría comprobables; cualquier edición del médico exige nueva respuesta.
- Eventos nuevos aparecen en routing keys, colas, DLX, listeners y contrato JSON documentado.

 **Referencias técnicas**

[Pey · Crear QR CoDi](https://docs.pey.mx/docs/api/create-qr/) · [Pey · Webhook de pago QR](https://docs.pey.mx/docs/webhooks/codi/qr/) · [Pey · Firma de webhooks](https://docs.pey.mx/docs/webhooks/introduction/) · [Stripe · Checkout y suscripciones](https://docs.stripe.com/payments/existing-customers?platform=web&ui=stripe-hosted) · [Stripe · Tipos de evento](https://docs.stripe.com/api/events/retrieve) · [Hackatón México · Reglas](https://hackatonmexico.com/reglas)

Los endpoints y eventos marcados “propuestos” son contratos de diseño para revisión, no funcionalidades existentes. Confirmar contra documentación vigente de proveedores antes de implementar.

**Estado del trabajo:** plan preparado para revisión. No se modificó código; los sprints están propuestos y pendientes de aprobación para implementación. Los sprints están propuestos para revisión del equipo; la implementación queda fuera de este documento.

Clinerya · Plan técnico colaborativo · 3 de diciembre de 2026 · Generado para compartir con el equipo
