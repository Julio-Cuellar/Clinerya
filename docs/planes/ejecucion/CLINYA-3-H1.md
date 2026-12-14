# CLINYA-3 · H1 — Por qué no se entrega el QR del anticipo

## Diagnóstico y causa raíz

La causa de que no salga el QR en el caso observado está en el salto de emisión a entrega: Payments publica `payment.codi.issued` únicamente cuando recibe y persiste una respuesta aceptada con `chargeId` y `qrString`. Si `createCharge` devuelve `UNKNOWN`, Payments guarda el estado ambiguo y publica `payment.codi.suspended`; Automation conserva `AWAITING_PAYMENT` y envía “Estamos verificando tu pago…”, sin buscar ni encolar QR. No es un fallo del antifraude: el caso de producción reportado tenía PRE_QR `ALLOW`, score 0.

El mecanismo real que explica el estado `UNKNOWN` es cualquier timeout, error de transporte, 5xx o respuesta 2xx sin datos obligatorios. El timeout total predeterminado de 5 s era corto para una solicitud que solicita a Banxico la creación de un QR. El entorno reportado usaba Pey real; no medí la duración de sus llamadas ni le hice llamadas, así que no puedo atribuir a esos dos intents concretos que tardaran más de 5 s. Sí reproduje el límite local: respuesta fake a los 5.5 s = `UNKNOWN` con el default viejo. Elevé el presupuesto por defecto a 3 s de conexión, 15 s de lectura y 20 s de operación total.

La ambigüedad no cambia de significado y no se reemite el cargo. La protección existente es correcta para no cobrar dos veces, pero si Pey creó un QR y la respuesta completa se perdió, el intent no guarda ni el IDC ni el payload. La conciliación no puede recuperar ese QR: el [GET de transacciones por QR](https://docs.pey.mx/docs/api/get-co-di-qr-transactions/) necesita el IDC y devuelve transacciones, no el `qrString`; el [webhook QR documentado](https://docs.pey.mx/docs/webhooks/codi/qr/) es de pago recibido y tampoco contiene el payload QR. La creación expone `qrString` en su [respuesta de alta](https://docs.pey.mx/docs/api/create-qr/). Mientras no haya pago/webhook, ese caso no puede recuperarse automáticamente con las operaciones disponibles en el contrato documentado.

## Saltos del flujo y cortes posibles

| Salto | Código y comportamiento | Posible corte / evidencia |
|---|---|---|
| Solicitud resuelta → Payments | [`RequestResolvedListener.java`](../../../clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/adapters/in/messaging/RequestResolvedListener.java#L32) ignora mensajes sin anticipo y delega el resto a `CodiIssuanceService`. | Cola de solicitud resuelta apagada/DLQ o `issuance-enabled=false` impide emisión; no explica estos intents que sí existen. |
| Cotización del anticipo | [`DepositPolicyService.java`](../../../clinerya-payments/clinerya-payments-domain/src/main/java/com/jclinical/payments/domain/policy/DepositPolicyService.java#L50) lee política/cuenta, calcula centavos y valida TTL/límite CoDi. | Política ausente/inactiva, cuenta inactiva, TTL fuera de rango o límite causan no emisión/rechazo antes de Pey. Datos facilitados y los intents de 100 centavos descartan este salto para los dos casos. H1 no cambió esta regla. |
| PRE_QR y creación | [`CodiIssuanceService.java`](../../../clinerya-payments/clinerya-payments-domain/src/main/java/com/jclinical/payments/domain/issuance/CodiIssuanceService.java#L266) renueva el hold, limita el TTL y llama una vez a `PeyClient.createCharge`; [`HttpPeyClient.java`](../../../clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/pey/HttpPeyClient.java#L63) hace POST `/codi/qr`, con `generateImage=true` y `metadata.intentId`. | Antifraude distinto de ALLOW, hold corto o rechazo definitivo impide el cobro. Timeout/IO/respuesta ambigua produce `Unknown`, sin reintento. Los defaults anteriores eran 1000/3000/5000 ms; ahora son 3000/15000/20000 ms en [`PeyClientConfiguration.java`](../../../clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/pey/PeyClientConfiguration.java#L18). |
| Respuesta y persistencia | [`HttpPeyClient.parseEmission`](../../../clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/pey/HttpPeyClient.java#L184) requiere `id` y `qrString`; `qrImage` base64/PNG inválida solo descarta la imagen ([líneas 200–219](../../../clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/pey/HttpPeyClient.java#L200)). [`CodiIssuanceService`](../../../clinerya-payments/clinerya-payments-domain/src/main/java/com/jclinical/payments/domain/issuance/CodiIssuanceService.java#L327) guarda ID, expiración, texto e imagen cuando la aceptación es válida. | Si se pierde cuerpo/ID/texto se pasa a `UNKNOWN`; si solo falla la imagen, el cargo sigue `ISSUED` y se entrega el texto QR. Test existente cubre PNG válido, ausente, inválido y el secreto fuera de logs (`HttpPeyClientTest`). No hallé evidencia de que el formato de imagen causara los intents observados. |
| Estado y evento | [`CodiIssuanceService.settle`](../../../clinerya-payments/clinerya-payments-domain/src/main/java/com/jclinical/payments/domain/issuance/CodiIssuanceService.java#L307): aceptación persistida → `ISSUED` + `PaymentCodiIssuedEvent`; ambigüedad → `UNKNOWN` + `PaymentCodiSuspendedEvent` ([líneas 320–344](../../../clinerya-payments/clinerya-payments-domain/src/main/java/com/jclinical/payments/domain/issuance/CodiIssuanceService.java#L320)). | No se publica `issued` desde `UNKNOWN`; un `attachChargeToUnknown` no publica evento. Por tanto Automation no recibe un evento de QR cuando solo se enlaza el cargo. |
| Barrido de conciliación | [`PaymentJobsConfig.java`](../../../clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/jobs/PaymentJobsConfig.java#L47) configura por defecto `unknown.review-after=PT1H`. [`PaymentJobsService.reconcileUnknown`](../../../clinerya-payments/clinerya-payments-domain/src/main/java/com/jclinical/payments/domain/jobs/PaymentJobsService.java#L256) busca el intent por edad; hace GET solo si el `chargeId` ya está guardado; sin él, tras el umbral pasa a `REVIEW_REQUIRED` y publica `suspended`. | El ciclo de jobs (60 s en el stack citado por el brief) deja el paso a revisión aproximadamente a la hora. Los dos intents se crearon entre 16:28 y 16:47 y se actualizaron entre 17:29 y 17:48, consistente con el umbral de una hora más el tick. Un QR perdido sin ID no es recuperable por este lookup. |
| Webhook tardío | [`WebhookProcessingService.java`](../../../clinerya-payments/clinerya-payments-domain/src/main/java/com/jclinical/payments/domain/webhook/WebhookProcessingService.java#L157) puede enlazar un intent desconocido por `metadata.externalMetadata.intentId` cuando llega el webhook de pago y continúa con ledger/antifraude posterior. | El webhook indica un pago ya recibido; no repone el QR. El pago sigue su evaluación antifraude y solo evidencia posterior puede llevarlo a confirmado. |
| Entrega QR en Automation | [`PaymentEventListeners.java`](../../../clinerya-automation/clinerya-automation-infra/src/main/java/com/jclinical/automation/infra/adapters/in/messaging/PaymentEventListeners.java#L29) consume `issued`/`suspended`. [`PaymentEventService.java`](../../../clinerya-automation/clinerya-automation-domain/src/main/java/com/jclinical/automation/domain/service/PaymentEventService.java#L96) adopta `issued`, lee PaymentQr y encola texto más imagen opcional; `suspended` solo avisa que se verifica ([líneas 120–160](../../../clinerya-automation/clinerya-automation-domain/src/main/java/com/jclinical/automation/domain/service/PaymentEventService.java#L120)). | El lector SQL solo devuelve intents `ISSUED` con payload ([`JdbcPaymentQrReader.java`](../../../clinerya-payments/clinerya-payments-infra/src/main/java/com/jclinical/payments/infra/adapters/out/persistence/JdbcPaymentQrReader.java#L24)). Un QR no puede salir de Automation si el evento/estado o payload faltan. El `issued` es idempotente por inbox/CAS: replay no reenvía. |
| Canal y proveedor | [`OutboundDispatcher.java`](../../../clinerya-automation/clinerya-automation-domain/src/main/java/com/jclinical/automation/domain/service/OutboundDispatcher.java#L78) usa el canal preferido (WhatsApp por defecto; Telegram si así lo prefirió el contacto), y aplica ventana/plantilla WhatsApp; para QR con imagen prueba la imagen y usa el texto íntegro de respaldo si falla ([líneas 131–144](../../../clinerya-automation/clinerya-automation-domain/src/main/java/com/jclinical/automation/domain/service/OutboundDispatcher.java#L131)). | Telegram entrega texto siempre y acepta imagen con pie; fuera de la ventana WhatsApp se requiere plantilla y su texto de parámetros. Esto puede fallar después de que el QR fue encolado. En los datos leídos, el único `FAILED` es paciente, intento 1, error “El canal de WhatsApp de la clínica no tiene credenciales”, creado 16:27:01; precede a los intents (mínimo 16:28:12), así que no es el QR de estos cobros. No expuse teléfono/cuerpo. |

### Evidencia de base real (solo SELECT)

- `automation.outbound_messages`: 1 `FAILED`, 27 `SENT`; el fallo mencionado es anterior a los dos intents y apunta a falta de credenciales WhatsApp.
- `payments.fraud_reviews`: 2 PRE_QR `ALLOW`.
- `payments.payment_intents`: 2 `REVIEW_REQUIRED`; el rango entre `created_at` y `updated_at` observado ronda 61 minutos.
- `automation.appointment_requests`: 2 `AWAITING_PAYMENT`.
- La causa exacta que hizo que Pey respondiera de forma ambigua no se puede demostrar con estos agregados de estado, sin medir aquella llamada; los logs del backend no se inspeccionaron.

## Cambios por archivo

- `clinerya-payments-infra/.../PeyClientConfiguration.java`: defaults de conexión/lectura/total pasan de 1000/3000/5000 a 3000/15000/20000 ms; todas siguen siendo configurables por propiedades.
- `clinerya-payments-infra/.../PaymentJobsConfig.java`: el timeout Pey usado para validar `orphan-after` comparte el nuevo default total de 20000 ms.
- `clinerya-payments-infra/src/test/.../PeyClientConfigurationTest.java`: servidor HTTP local retrasa una respuesta aceptada 5.5 s y verifica emisión única aceptada con los defaults configurados.
- `docs/planes/ejecucion/CLINYA-3-H1.md`: este diagnóstico, evidencia, saltos y límites.

No toqué pagos/anticipo, la máquina de estados de `AppointmentRequest`, automatización de entrega ni el esquema. La lógica ya evita la reemisión ciega, tolera imagen ausente/malformada y entrega según canal; las pruebas existentes cubren esas rutas. Sin el identificador que se perdió no existe llamada Pey documentada que permita reconstruir el QR pendiente.

## Pruebas

**ROJO observado (antes del cambio):**

```text
env JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Djacoco.skip=true -Dtest=PeyClientConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false
```

Resultado real: falla `defaultTimeoutsAllowPeyToReturnAChargeAfterFiveSeconds`: el fake local responde a los 5.5 s y el cliente devolvió `Unknown[]` bajo el límite predeterminado de 5 s; el test esperaba `Accepted`.

**VERDE tras cambiar los defaults:** el mismo comando terminó `BUILD SUCCESS`, `PeyClientConfigurationTest` 1/1.

**Suite completa de los módulos afectados y dependencias (`-am`):**

```text
env JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m mvn -o test -pl clinerya-payments/clinerya-payments-domain,clinerya-payments/clinerya-payments-infra,clinerya-automation/clinerya-automation-domain,clinerya-automation/clinerya-automation-infra -am -Djacoco.skip=true
```

Resultado real: `BUILD SUCCESS`; verdes Payments domain/infra y Automation domain/infra, incluidos `HttpPeyClientTest`, emisión, jobs, consumidores, `PaymentQrDeliveryTest`, `OutboundDispatcherTest` y pruebas de Telegram.

**Arquitectura solicitada:**

```text
env JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m mvn -o test -pl clinerya-app -am -Djacoco.skip=true -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false
```

Resultado real: `BUILD SUCCESS`.

## Sin verificar / pedidos a otros frentes

- No ejecuté `tools/e2e/pey_payment_flow_e2e.py`: conecta al stack y puede parar/reiniciar su contenedor fakepey; el brief prohíbe tocar el stack/containers. La prueba nueva sí usa un `HttpServer` falso local. Las pruebas Automation existentes ejercitan dobles de QR y canal, pero no una única prueba cross-module punta a punta.
- No verifiqué la latencia real de Pey ni el entorno efectivo de las propiedades; no se llamó a la API real. Los overrides explícitos del despliegue pueden seguir imponiendo timeouts menores.
- No probé la plantilla Meta o WhatsApp de esta clínica ni la entrega externa. El único FAILED encontrado no corresponde temporalmente a estos intents.
- No hay pedido de edición a H2: solo informar que `UNKNOWN` tiene revisión tras PT1H y pedirles considerar si el estado/UX de solicitud debe comunicar revisión prolongada sin sugerir reemisión.
- **Decisión para el supervisor:** confirmar con Pey si existe (o solicitar) una operación segura para recuperar un QR pendiente por metadata externa/idempotency key. Con el contrato disponible, no reemitir. La base temporal `h1_qr_anticipo` se creó con migraciones, pero la limpieza falló: Docker dejó de exponer `/home/julio_jcode/.docker/desktop/docker.sock` y el intento de escalación fue rechazado; queda pendiente eliminar esa base temporal.

## Mensaje de commit propuesto

`CLINYA-3 H1: ampliar timeouts de emisión Pey`

RED/GREEN: el fake HTTP tardío (5.5 s) devolvió UNKNOWN con el límite previo de 5 s; con defaults 3/15/20 s fue Accepted y la suite afectada y arquitectura terminaron verdes. No ejecutado: E2E del stack fakepey, prueba externa Meta/Telegram y verificación con Pey real (prohibidas); causa temporal exacta de las llamadas reales no medible sin logs/latencia; eliminación de la DB temporal bloqueada por Docker inaccesible.
