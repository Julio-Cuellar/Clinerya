# Migraciones de billing V76 a V81

Documentación y evidencia exigidas por las reglas 1.7 y 1.7.1 de «Reglas del proyecto y arquitectura modular de Clinerya» (Confluence). Subtarea CLINYA-33, tarea CLINYA-29.

Estas migraciones ya están en `main` y son históricas: **no se renumeran ni se editan** (las enteras llegan hasta V81; las nuevas usan `V<AAAAMMDD>_<HHMM>__nombre.sql`). Cualquier corrección va en una migración nueva.

**Propietario de todas:** módulo `billing` (esquema `billing`). Ninguna lleva claves foráneas hacia otros módulos; `clinic_id` es un identificador de correlación.

## Qué hace cada una

| Versión | Objetivo | Objetos | Reversión |
|---|---|---|---|
| V76 `billing_clinic_entitlements` | Plan de cada clínica (sin fila = sin plan). Sin relleno: no había clínicas en producción. | Esquema `billing`; tabla `clinic_entitlements`; índice `idx_attachments_clinic_id` sobre `attachments.attachments(clinic_id)` para sumar el almacenamiento por clínica. | `DROP TABLE billing.clinic_entitlements; DROP INDEX attachments.idx_attachments_clinic_id;` El esquema se elimina al final si queda vacío. |
| V77 `billing_entitlement_audit` | Bitácora de cada cambio de plan. | Tabla `entitlement_audit`; índice `idx_entitlement_audit_clinic`. | `DROP TABLE billing.entitlement_audit;` |
| V78 `billing_stripe_webhook_events` | Bandeja de entrada de webhooks: cada evento se procesa una vez. | Tabla `stripe_webhook_events` (clave `event_id`). | `DROP TABLE billing.stripe_webhook_events;` |
| V79 `billing_stripe_subscriptions` | Instantánea local de la suscripción y su clínica; descarta eventos fuera de orden y alimenta el vencimiento de la gracia. | Tabla `stripe_subscriptions`; índice `idx_stripe_subscriptions_clinic`. | `DROP TABLE billing.stripe_subscriptions;` |
| V80 `billing_stripe_applied_invoices` | Una factura pagada concede plan una sola vez. | Tabla `stripe_applied_invoices`. | `DROP TABLE billing.stripe_applied_invoices;` |
| V81 `billing_event_outbox` | Bandeja de salida transaccional de eventos de facturación hacia RabbitMQ. | Tabla `event_outbox`; índices `idx_billing_event_outbox_due` e `idx_billing_event_outbox_published`. | `DROP TABLE billing.event_outbox;` |

**Orden y dependencias:** se aplican en orden de versión. Solo V76 depende de algo ajeno: la tabla `attachments.attachments`, creada por migraciones anteriores a V55.

**Reversión:** las seis solo crean objetos, así que se revierten borrando lo que crean, en orden inverso (V81 a V76). Perderían los datos de facturación que contengan, por lo que en un entorno con clínicas reales se exporta antes. Después hay que quitar las filas correspondientes de `flyway_schema_history`. Los cambios destructivos del esquema se planifican con expandir–migrar–contraer y autorización aparte.

**Compatibilidad:** son aditivas. El código anterior que no usa `billing` sigue funcionando. Sin plan, una clínica no puede usar los módulos de pago, que es el comportamiento buscado.

## Rango reservado y relación con otras ramas

- Billing reserva **V76 a V81**.
- La rama `feat/automatizacion-agentica` usa **V55 a V75** (21 migraciones, esquemas de automatización y `messaging`). Ninguna migración de billing referencia sus objetos ni al revés (revisado el 7 de diciembre de 2026).
- Billing se integró en `main` **antes** que automatización. La regla 3 de 1.7.1 pide lo contrario (primero la de versiones más bajas), así que automatización llegará con versiones menores que las ya aplicadas. Lo cubre `spring.flyway.out-of-order: true` (ver evidencia, escenario C).
- **Dos outboxes:** `billing.event_outbox` (V81) y `messaging.outbox_events` (V56 de automatización). Son esquemas distintos y no chocan. **Decisión de CLINYA-30:** conviven. Billing conserva `billing.event_outbox` (cada cambio de estado y su evento se guardan en la misma transacción SQL de Billing) y `messaging.outbox_events` sigue siendo de la automatización. Unificarlas no aporta nada hoy y obligaría a cambiar el despachador de Billing, ya probado; se puede reabrir si algún día hay un tercer productor.

## Evidencia (Flyway 11.7.2 real, PostgreSQL 18.6, bases temporales)

Ejecutado el 7 de diciembre de 2026 contra bases temporales, con la misma configuración que `application.yml` (`baseline-on-migrate: true`, `out-of-order: true`). Las bases se eliminaron al terminar. `medicloud` solo se leyó.

| Escenario | Resultado |
|---|---|
| A. Base vacía con las migraciones de `main` | 55 de 55 aplicadas sin errores; existen las 6 tablas de `billing`; `validate` válido. |
| B. Base con datos existentes (copia de la base de desarrollo: 3 usuarios, 3 clínicas, sin billing) | V76 a V81 aplicadas (6); los datos quedan intactos; `validate` válido. |
| C1. V55 a V75 de automatización sobre una base que ya tiene V76 a V81, **con** `out-of-order: false` | Falla: «Detected resolved migration not applied to database: 55…». Es lo que ocurriría sin la red de seguridad. |
| C2. Lo mismo **con** `out-of-order: true` (configuración actual) | 21 migraciones aplicadas sin errores. |
| D. Unión completa (`main` + automatización) en base vacía | 76 migraciones aplicadas sin errores, en orden de versión (54, 55, …, 81); `validate` válido. |
| Validador del repositorio (`tools/migrations/check_migrations.py --base-ref origin/main`) y sus 14 pruebas | «Migraciones OK» y 14 pruebas en verde. |

### Advertencia para la base de desarrollo local

La base `medicloud` de la máquina de desarrollo tiene aplicadas **V55 «clinic plan code» y V56 «stripe billing»**, de una rama local anterior (`codex/ux-expediente-contabilidad-dashboard`, 6 de diciembre) que nunca llegó a `main`. Esas versiones no existen en el repositorio, por lo que Flyway las marca como `MISSING_SUCCESS` y `validate` falla; además, V55 y V56 de automatización usan los mismos números con otro contenido y chocarían por checksum. Solo afecta a esa base local (no es un entorno compartido): se resuelve recreándola desde cero o limpiando esas dos filas del historial junto con sus objetos. Es una decisión de quien mantiene esa base.
