# Evidencia TDD: aislamiento por plan (CLINYA-24 a CLINYA-28)

Fuente: plan de planes Plus/Pro/Max. Las etapas CLINYA-24 a 28 son el aislamiento por plan (sin Stripe); CLINYA-29 agrega Stripe, el registro con plan y el cierre (ver la sección «CLINYA-29»). Los consumidores de eventos en Accounting y Notifications son CLINYA-30 (ver la sección «CLINYA-30»); la validación final queda en CLINYA-31.

| Etapa | Jira | Commit | Qué se garantiza | Pruebas |
|---|---|---|---|---|
| 0 | CLINYA-24 | f5bb23d | Catálogo Plus/Pro/Max acumulativo; cada permiso clasificado; reportes avanzados separados | ClinicPlanCatalogTest, PlanSnapshotTest, IncomeStatementServiceTest, ClinicStaffServiceTest |
| 1 | CLINYA-25 | 612d92e | Plan por clínica (migraciones V76/V77), caché con TTL, auditoría de cambios | módulos billing-domain/infra, DevDataSeederTest |
| 2 | CLINYA-26 | 6acd12c | Permiso efectivo = plan ∩ rol/overrides; conceder fuera del plan → 409 PLAN_FEATURE_NOT_INCLUDED; sin plan → nada habilitado | ClinicStaffServiceTest, StaffInfrastructureAdaptersTest |
| 3 | CLINYA-27 | 589de1f | Límites de usuarios, consultorios y almacenamiento → 409 PLAN_LIMIT_EXCEEDED; el titular no ocupa lugar | PlanLimitGuardTest, ClinicRoomServiceTest, AttachmentServiceTest, UserControllerTest, ClinicOwnerAdapterTest |
| 4 | CLINYA-28 | 05574a1 | Endpoints de plan/consumo/catálogo público con rate limit; asignación manual tras flag; UI de plan | PlanControllersTest (9), ClinicPlanUsageAdapterTest (2), RateLimitingFilterTest (8), planQuota.test.ts (9), api.test.ts |

Cada etapa se hizo en RED→GREEN (RED: test que falla antes de implementar). Validación: `mvn -B -o install` del reactor completo en verde (incluye PermissionEnforcementArchTest y los umbrales de cobertura configurados); frontend `vitest run` 58 pruebas en verde.

## Huecos conocidos
- ~~Migraciones V76/V77 no probadas contra PostgreSQL real~~: resuelto en CLINYA-33; V76 a V81 se ejecutaron con Flyway real en base vacía y con datos (ver `docs/migraciones-billing-v76-v81.md`). La consulta nativa con `pg_advisory_xact_lock` sigue sin prueba propia contra PostgreSQL.
- `tsc -b` falla solo en tests ajenos por falta de `@testing-library` en `node_modules` (previo a estos cambios).
- `MANAGE_CLINIC_BACKUPS` quedó clasificado en Max (no estaba en la matriz): confirmar.
- Una clínica sin plan no tiene permisos operativos hasta asignarle uno (asignación manual tras `app.billing.manual-assignment-enabled=true`).

## CLINYA-29: Stripe, registro con plan y cierre

Regla de oro: el plan solo se activa con un `invoice.paid` verificado; el retorno del navegador nunca concede nada. Los eventos se procesan una sola vez (bandeja de entrada) y los cambios de plan salen por una bandeja de salida transaccional (`billing.event_outbox`).

| Etapa | Jira | Commit | Qué se garantiza |
|---|---|---|---|
| Stripe | CLINYA-29 | c946715 | Checkout, portal y webhook con firma verificada y bandeja de entrada idempotente |
| UI | CLINYA-29 | a81ae3d | Elegir plan antes de configurar la clínica, pantalla de retorno e historial de facturas |
| Sesión | CLINYA-29 | 7f64e42 | Token vencido → 401 para que el cliente renueve la sesión |
| Solo lectura | CLINYA-29 | ce1a2a6, 3d32076 | Plan vencido (LAPSED): se bloquea escribir y se ocultan las acciones de escritura |
| Gracia | CLINYA-29 | 76c1ac1 | Pago fallido abre 7 días de gracia; al vencer pasa a LAPSED sin esperar otro evento |
| Conciliación | CLINYA-29 | dbe757c | Revisión diaria contra Stripe que corrige suscripciones desfasadas |
| Eventos | CLINYA-29 | 92e4865 | `billing.entitlement.changed` y `billing.invoice.paid` por outbox con reintentos |
| Almacenamiento | CLINYA-29 | a5de4ab | Paquetes de almacenamiento extra en el Checkout |
| Cierre CI | CLINYA-29 | f88923c, 847e2cd | `npm audit` limpio (dompurify 3.5.1); umbral global de cobertura 80 % |
| Migraciones | CLINYA-33 | 78d9411 | V76 a V81 documentadas y ejecutadas con Flyway real en base vacía y con datos |
| Registro con plan | CLINYA-34 | 8aa7e17 | El plan del enlace de registro se recuerda y lleva directo a Checkout, una sola vez |
| Prueba | CLINYA-35 | a52582f | La prueba de 14 días solo aplica a la primera suscripción de la clínica |
| Cierre | CLINYA-37 | (esta etapa) | JavaDoc de las APIs públicas de billing y del plan de `core`; este reporte |

### Validación ejecutada (2026-12-07)
- `mvn -B -o -pl clinerya-billing/clinerya-billing-infra -am test`: 144 pruebas, 0 fallos (la fase 3 la corrió antes de los comentarios); con `core` incluido tras el JavaDoc: 182 pruebas, 0 fallos ni errores.
- Frontend `vitest run`: 81 archivos, 356 pruebas en verde; `tsc --noEmit` sin errores fuera de los tests; `npm run build` correcto.
- La prueba de 14 días (CLINYA-35) se escribió en RED y se confirmó que fallaba antes de implementar.

### Verificación en vivo (Stripe de pruebas, sin cobros reales; detalle en CLINYA-36)
- Entrega a RabbitMQ: dos eventos que acumulaban 19 intentos fallidos con el broker apagado se publicaron al reintentar y llegaron a una cola temporal enlazada a `billing.#`; la cola se borró al terminar.
- Webhook repetido: `stripe events resend` dos veces → 200 en ambas y los contadores (eventos, facturas aplicadas, bandeja, auditoría) no cambiaron en el segundo reenvío.
- Primera suscripción: la clínica sin suscripción ve «14 días de prueba» y su Checkout nace con total cero (la API de Stripe no expone `trial_period_days` en la sesión, por eso la evidencia es el total).
- Nota de entorno: `mvn -pl clinerya-app spring-boot:run` usa el JAR de billing instalado en `~/.m2`; tras cambiar billing hay que ejecutar `mvn -pl clinerya-billing/clinerya-billing-infra -am install -DskipTests` o el backend no ve el cambio.

### JavaDoc (regla 1.8)
Se documentaron los tipos y métodos públicos de `clinerya-billing/*` y del paquete `core/plan`. Quedan sin comentario a propósito los 12 métodos `@Bean` de `BillingDomainConfig` y `StripeBillingConfig`, que son cableado de Spring y no API. El proyecto no tiene herramienta de JavaDoc configurada y `javadoc -Xdoclint` del JDK no resuelve las dependencias (Kotlin, Lombok), así que la comprobación fue un script que busca declaraciones públicas sin comentario previo.

### Huecos abiertos de CLINYA-29
- Sin verificar en vivo: la **segunda suscripción sin prueba** (el Checkout de una clínica que ya tuvo suscripción), el **portal de facturación con cambio de plan** y un **paquete de almacenamiento pagado** que llegue a `extra_storage_bytes`. Requieren la sesión del titular de una clínica con suscripción y/o la tarjeta de prueba. Los cubren pruebas unitarias del controlador y de la fábrica de Checkout, no una prueba end to end.
- No existe aún un evento de gracia o vencimiento en la base de prueba, así que ese tercer evento de la bandeja no se vio publicado.
- Hay dos bandejas de salida: `billing.event_outbox` (esta rama) y `messaging.outbox_events` (rama de automatización). Decidido en CLINYA-30: conviven (ver la sección «CLINYA-30»).
- Los consumidores de los eventos (colas, reintentos y DLQ) se hicieron en CLINYA-30. La «bandeja de entrada» de los consumidores no existe: la idempotencia es por `sourceEventId` en Accounting y por clave estable en Notifications.
- Ocultar las acciones de escritura en unas 20 pantallas restantes, retirar las tablas heredadas `billing.stripe_*_legacy` y confirmar la clasificación de `MANAGE_CLINIC_BACKUPS` siguen pendientes.

## CLINYA-30 — Accounting y Notifications

Billing ya publicaba tres eventos por su outbox; esta etapa agrega quien los consume. No se tocó Billing.

| Evento | Cola | Consumidor | Resultado |
|---|---|---|---|
| `billing.invoice.paid` | `are.billing.invoice.paid` | Accounting, `BillingInvoicePaidListener` → `SubscriptionRevenueService` | Póliza en la clínica de plataforma |
| `billing.invoice.payment_failed` | `notifications.billing.payment_failed` | Notifications, `BillingPaymentFailedListener` → `BillingNotificationService` | Aviso CRITICAL con la fecha límite de la gracia |
| `billing.entitlement.changed` | `notifications.billing.entitlement_changed` | Notifications, `BillingEntitlementChangedListener` → `BillingNotificationService` | Aviso según el cambio |

Las tres colas son durables y mandan sus mensajes fallidos a `jclinical.dlx`; de ahí caen en `are.dlq` (Accounting) o `notifications.dlq` (Notifications). Los listeners usan `domainEventListenerContainerFactory`: 3 intentos con espera de 5 s, 30 s y ~2 min, y después el mensaje pasa a la cola de errores.

### Libro de plataforma (Accounting)
- Asiento de una factura de Plus ($299 + IVA = 34 684 centavos): Debe `11500` Stripe por cobrar 346.84; Haber `41100` Ingresos por suscripciones 299.00; Haber `21400` IVA trasladado 47.84. Se usan códigos libres (`11300` y `21200` ya estaban ocupados). `41100` empieza con 4, así que entra solo al estado de resultados.
- El evento solo trae el total cobrado: el importe sin IVA se calcula dividiendo entre `1 + app.billing.platform.vat-rate` y se redondea a centavos; el IVA es la diferencia, así que la póliza siempre cuadra.
- Idempotencia: el diario guarda el origen como UUID y el evento trae `"stripe-invoice:in_..."`; se deriva un UUID determinista del texto (sin migración). Un reenvío se ignora; `source_event_id` es único en la base de datos, así que también lo protege una entrega concurrente.
- No genera póliza: la factura de $0 (inicio de prueba). Van a la cola de errores: evento sin `sourceEventId`, clínica o fecha, monto negativo, moneda distinta de MXN, o clínica de plataforma sin configurar.
- Configuración (`application.yml`): `app.billing.platform.clinic-id` (`APP_BILLING_PLATFORM_CLINIC_ID`) y `app.billing.platform.vat-rate` (`APP_BILLING_PLATFORM_VAT_RATE`, 0.16). Sin id la aplicación arranca, pero las facturas con cobro quedan en `are.dlq` y se pueden reprocesar al configurarlo. `journal_entries.clinic_id` no tiene llave foránea, así que la clínica de plataforma no necesita existir como fila para que el asiento se guarde; sí la necesita quien quiera consultar el libro desde la pantalla de contabilidad.

### Configurar la clínica de plataforma
Hay que hacerlo una vez por entorno (local, staging, producción), antes de que llegue el primer cobro real.
1. **Elegir o crear la clínica.** Usa una clínica real de Clinerya, por ejemplo una creada registrándote normalmente como «Clinerya (plataforma)». Así quien entre a ella ve el libro de ingresos por suscripciones en Contabilidad. Cualquier UUID guarda el asiento (no hay llave foránea), pero con uno inventado nadie puede consultarlo desde la pantalla.
2. **Sacar su UUID** (tabla `core.clinics`, columnas `id`, `name`, `created_at`):
   ```sql
   SELECT id, name FROM core.clinics ORDER BY created_at;
   ```
3. **Pasarlo al backend** como variable de entorno `APP_BILLING_PLATFORM_CLINIC_ID`:
   - Local (IDE o `mvn spring-boot:run`): `APP_BILLING_PLATFORM_CLINIC_ID=<uuid> SPRING_PROFILES_ACTIVE=local mvn -pl clinerya-app spring-boot:run`.
   - Docker o producción: añadirla al `.env` del `docker-compose` (fuera de este repositorio) y reiniciar el contenedor del backend.
   - Opcional: `APP_BILLING_PLATFORM_VAT_RATE` cambia el IVA (0.16 por defecto).
4. **Reprocesar lo atrasado.** Las facturas con cobro que llegaron antes de configurar la variable quedaron en `are.dlq`. Para registrarlas, devuélvelas a `are.billing.invoice.paid` (por ejemplo con la función de mover mensajes del panel de RabbitMQ); el asiento es idempotente, así que un mensaje repetido no duplica nada. El repositorio no incluye una herramienta para hacerlo.

### Avisos (Notifications)
Son de la clínica, no de una persona (el modelo de notificaciones no tiene destinatario), llevan `sourceModule` `BILLING` y `actionPath` `/configuracion`, y cada uno tiene una clave estable para que un reenvío no lo duplique.
- Pago fallido: clave `payment-failed:<factura>`; menciona el plan y la fecha límite (zona `America/Mexico_City`); caduca ese día.
- Primera activación, pago recibido tras gracia o vencimiento, cambio de plan (SUCCESS) y plan vencido (CRITICAL).
- No avisa de la entrada a gracia (ya la cubre el pago fallido) ni de una renovación ACTIVE → ACTIVE del mismo plan.
- Sin correo: el plan original lo mencionaba, el ticket no.

### Decisiones
- Outbox: conviven `billing.event_outbox` y `messaging.outbox_events`; ver `docs/migraciones-billing-v76-v81.md`.

### Huecos abiertos de CLINYA-30
- `ClinicPlanService.assignPlan` publica `billing.entitlement.changed` en **cada** asignación, también en una renovación sin cambios, y el evento no trae los extras anteriores. Por eso un cambio solo de extras (usuarios o almacenamiento) sobre el mismo plan no genera aviso. Arreglarlo exige que Billing publique solo el cambio efectivo o que el evento incluya los extras anteriores.
- ~~Los enlaces reales de RabbitMQ no se probaron contra un broker.~~ Se probaron en CLINYA-31 y destaparon un defecto del ruteo a la cola de errores, ya corregido (ver la sección «CLINYA-31»).
- Depósitos de Stripe a bancos, reembolsos y el gasto en el libro de la clínica que paga siguen fuera de alcance.

## CLINYA-31 — Validación final de planes y Stripe en modo de prueba (2026-12-07)

### Resultado
- `mvn -B clean verify`: BUILD SUCCESS. `PermissionEnforcementArchTest`: 2 pruebas en verde.
- Frontend: `npm run test:coverage` 85 archivos y 385 pruebas en verde; `npm run build` correcto.
- Cobertura combinada **85.29 %** (backend 87.39 %, frontend 81.98 %). Umbral del CI: 80 % global, 81.30 % backend, 69.48 % frontend. El ticket pedía 85 % y también se cumple.
- Prueba en vivo con Stripe de pruebas (cuenta *sandbox*, sin cobros reales), backend sobre una base nueva y RabbitMQ real:

| Escenario | Resultado |
|---|---|
| Alta con prueba de 14 días | Plan PLUS `ACTIVE`; factura de $0 sin asiento; aviso «Tu plan cambió a Plus» |
| Cambio de plan | PLUS → PRO; aviso «Tu plan cambió a Pro» |
| Cobro de $116.00 | Asiento `11500` Debe 116.00, `41100` Haber 100.00, `21400` Haber 16.00; cuadra |
| Pago fallido | Plan `GRACE` con vencimiento a 7 días; aviso CRITICAL «No pudimos cobrar tu suscripción» |
| Fin de la gracia | `LAPSED` y aviso «Tu plan de Clinerya venció». Lectura 200; escritura 409 `PLAN_LAPSED_READ_ONLY` |
| Recuperación | Al pagar la factura vuelve a `ACTIVE`; aviso «Recibimos tu pago» y segundo asiento |
| Stripe apagado | El plan se consulta; la asignación manual de PLUS (2 usuarios, 1 consultorio, 10 GiB) funciona; con `ACTIVE` se escribe y con `LAPSED` se bloquea |
| Colas de CLINYA-30 | `are.billing.invoice.paid`, `notifications.billing.payment_failed` y `notifications.billing.entitlement_changed` con 1 consumidor cada una |

Cómo se hizo: las suscripciones se crearon con el CLI de Stripe usando `pm_card_visa` y `pm_card_chargeCustomerFail`, con la misma metadata que arma el Checkout (`clinicId`, `planCode`, `extraUsers`, `extraStorageBytes`). El fin de la gracia se forzó adelantando `grace_until` en la base de pruebas, y el programador (cada hora, primera pasada al minuto de arrancar) hizo el resto. No se ejercitó el botón de Checkout de Stripe (lo cubrió CLINYA-36).

### Defecto encontrado y corregido: la cola de errores perdía los mensajes
Con la clínica de plataforma sin configurar, la factura cobrada fallaba tres veces (5 s y 30 s de espera) y el mensaje **desaparecía**: `are.dlq` seguía en 0. `RepublishMessageRecoverer` antepone `error.` a la clave de ruteo por defecto y `jclinical.dlx` es un exchange `direct` enlazado con la clave sin prefijo, así que RabbitMQ lo descartaba. Afectaba a todos los consumidores (Accounting, Notifications, Inventory e Integrations), no solo a los de CLINYA-30.
- Arreglo: `RabbitListenerRetryConfig.deadLetterRecoverer` usa `setErrorRoutingKeyPrefix("")`. Prueba de regresión `RabbitMessagingConfigTest.exhaustedMessageIsRepublishedToTheDeadLetterExchangeWithItsOriginalRoutingKey` (se vio fallar con `error.billing.invoice.paid` antes del arreglo).
- Comprobado en vivo: tras el arreglo, la misma falla deja 1 mensaje en `are.dlq`.
- Lo que pasó antes del arreglo no se puede recuperar: esos mensajes ya se habían descartado.

### Pasos de operación
1. **Claves de Stripe** (solo variables de entorno, nunca en el repositorio): `APP_BILLING_STRIPE_ENABLED=true`, `STRIPE_SECRET_KEY` (`sk_test_...` en pruebas) y `STRIPE_WEBHOOK_SECRET`. Con `APP_BILLING_STRIPE_ENABLED=false` (valor por defecto) los planes funcionan con asignación manual (`APP_BILLING_MANUAL_ASSIGNMENT_ENABLED=true`, solo administrador de plataforma).
2. **Webhook en local:** `stripe listen --forward-to localhost:8082/api/v1/billing/webhook`; el secreto que imprime es el `STRIPE_WEBHOOK_SECRET`.
3. **Clínica de plataforma:** definir `APP_BILLING_PLATFORM_CLINIC_ID` (ver «Configurar la clínica de plataforma»).
4. **Base de datos:** si una base local trae migraciones de una numeración anterior (por ejemplo 55 y 56 de otra rama), Flyway rechaza el arranque con «Detected applied migration not resolved locally». Se resuelve con una base nueva o con `flyway repair`, que decide el dueño de esa base.
5. **JAR de los módulos:** `mvn -pl clinerya-app spring-boot:run` usa los módulos instalados en `~/.m2`. Tras cambiar un módulo hay que ejecutar `mvn -B -pl clinerya-app -am install -DskipTests`.
6. **Cola de errores:** los mensajes agotados llegan a `are.dlq` o `notifications.dlq`. Para reprocesarlos hay que devolverlos a la cola de origen (por ejemplo con un *shovel* o desde el panel de RabbitMQ); no hay una herramienta en el repositorio y este paso no se probó.
7. **Limpieza tras probar con Stripe:** cancelar la suscripción, borrar el cliente y archivar el producto de prueba.

### Huecos abiertos de CLINYA-31
- El Checkout con Stripe apagado responde 500 genérico; debería ser un error claro (por ejemplo 503 «pagos no disponibles»).
- El cambio de plan se simuló actualizando el precio y `metadata.planCode` de la suscripción. Falta confirmar que el portal de facturación real actualiza esa metadata; si no, un cambio hecho en el portal no cambiaría el plan en Clinerya.
- Siguen sin verificarse en vivo la segunda suscripción sin prueba, un paquete de almacenamiento pagado y una renovación con fallo real (con reloj de pruebas de Stripe).
- Los avisos de renovación y de cambios solo de extras siguen sin generarse (hueco de CLINYA-30).
