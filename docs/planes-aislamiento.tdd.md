# Evidencia TDD: aislamiento por plan (CLINYA-24 a CLINYA-28)

Fuente: plan de planes Plus/Pro/Max. Las etapas CLINYA-24 a 28 son el aislamiento por plan (sin Stripe); CLINYA-29 agrega Stripe, el registro con plan y el cierre (ver la sección «CLINYA-29»). Consumidores de eventos, Accounting/Notifications y la validación final quedan en CLINYA-30 y 31.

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
- Hay dos bandejas de salida: `billing.event_outbox` (esta rama) y `messaging.outbox_events` (rama de automatización). Su unificación se decide en CLINYA-30.
- Los consumidores de los eventos (colas, bandeja de entrada, reintentos y DLQ) son CLINYA-30.
- Ocultar las acciones de escritura en unas 20 pantallas restantes, retirar las tablas heredadas `billing.stripe_*_legacy` y confirmar la clasificación de `MANAGE_CLINIC_BACKUPS` siguen pendientes.
