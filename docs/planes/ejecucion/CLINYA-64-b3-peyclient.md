# Informe de ejecución — CLINYA-64 B3

## Trabajo realizado

Implementé el puerto `com.jclinical.payments.domain.pey.PeyClient`, modelos inmutables de solicitud/cobro y resultados tipados Accepted/Rejected/Unknown y Found/ConclusiveNotFound/Inconclusive. El identificador estable de idempotencia es `intentId`; los importes del dominio son `long` en centavos.

Implementé `HttpPeyClient` y la configuración condicional por `app.payments.pey.api-key`, URL base y timeouts de conexión/lectura/total. La URL base exige HTTPS salvo loopback de pruebas. La conversión pesos↔centavos ocurre solo en el adaptador. No hay reintentos HTTP. La clave se envía en la cabecera y no se incluye en logs ni errores. La configuración de rutas, campos y cabeceras está concentrada en `PeyApiAssumptions`, marcada **SUPUESTO — validar en B3-spike**. Los supuestos pendientes se detallan en `b3-supuestos-pey.md`.

Commit: no creado. `git add` fue bloqueado porque el índice compartido está en `/home/julio_jcode/Documentos/Clinerya-1/.git/worktrees/CLINYA-64-b3-peyclient/index.lock`, fuera de las rutas escribibles. El orquestador debe incluir estos cambios y este informe en el commit B3.

## Pruebas y evidencia

- RED de contrato: `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m mvn -o -q test -pl clinerya-payments/clinerya-payments-domain -am` falló inicialmente por los símbolos `PeyChargeRequest`, `PeyChargeMode`, `PeyChargeResult` y demás modelos aún no implementados.
- GREEN de dominio: el mismo comando terminó correctamente: 19 pruebas, 0 fallos, 0 errores, 0 omitidas (incluye 2 pruebas nuevas del contrato).
- Compilación de infraestructura: `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m mvn -o -q test-compile -pl clinerya-payments/clinerya-payments-infra -am` terminó correctamente, incluyendo compilación de las pruebas locales.
- La secuencia RED→GREEN quedó demostrada en el contrato de dominio. La prueba HTTP se escribió pero no se pudo observar un RED funcional de sus escenarios porque el socket loopback se bloqueó antes de iniciar cada caso; no presento la suite de infraestructura como TDD verde.
- Suite HTTP local: `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m mvn -o -q test -pl clinerya-payments/clinerya-payments-domain,clinerya-payments/clinerya-payments-infra -am` no pudo ejecutarse en este sandbox: 5 casos fallaron durante `HttpServer.create` con `SocketException: Operation not permitted`, antes de entrar a los tests. Se solicitó ejecución fuera del sandbox y la aprobación fue rechazada (`approval request failed`). No se cuenta como PASS.
- Escribí pruebas para éxito, 401/422, 5xx, timeout, JSON inválido, replay con la misma llave, importes de 1 centavo y 10 000.50 pesos, consulta 404 no concluyente y captura de logs DEBUG para la llave. Su comportamiento HTTP no está verificado por la restricción de socket.
- No se midió cobertura: JaCoCo no está configurado en el alcance ejecutado y los tests HTTP no pudieron correr. No afirmo haber alcanzado el 80 %.

## No ejecutado / límites

No hubo llamadas de red a Pey, cobros, base de datos ni Docker. No se ejecutó una prueba de contrato con Pey porque falta documentación y llave; ese es el propósito pendiente del B3-spike. La suite de `HttpServer` local no pudo abrir sockets en el sandbox.

## Contratos para integración

- Puerto: `PeyClient.createCharge(PeyChargeRequest)` y `PeyClient.getCharge(String reference)`.
- `PeyChargeRequest(UUID intentId, long amountCents, PeyChargeMode mode)`; `idempotencyKey()` devuelve `intentId.toString()`; modos `PUSH` y `QR`.
- Creación: `PeyChargeResult.Accepted(PeyCharge)`, `Rejected(reasonCode)` solo para HTTP 401/422 (supuesto pendiente) y `Unknown` para timeout/respuesta ambigua. No se debe reintentar `Unknown` a ciegas.
- Consulta: `PeyChargeLookupResult.Found(PeyCharge)`, `ConclusiveNotFound` solo si se habilita explícitamente la garantía del proveedor, o `Inconclusive`. 404 queda inconcluso por defecto.
- `PeyCharge` contiene `reference`, `chargeId`, `amountCents`, `expiresAt` como `Instant` UTC y `qrPayload`. El identificador `chargeId` conserva el nombre del webhook existente; el webhook actual solo lee `eventType`, `transactionId`, `chargeId` y `paidAmountCents`.
- Supuestos HTTP provisionales: `POST /charges`, `GET /charges/by-reference/{reference}`, `Authorization: Bearer`, `Idempotency-Key`, solicitud `reference/amount/currency/channel`, respuesta `reference/chargeId/amount/expiresAt/qrPayload`. Todos requieren confirmación.

## Alcance y dudas

Archivos modificados: únicamente código de dominio/infra Pey, sus pruebas y los dos documentos B3 de `docs/planes/ejecucion/`. Ningún archivo fuera del alcance B3 ni servicio externo fue tocado.

Discrepancia pendiente para el orquestador: el estado `Rejected` depende de confirmar que HTTP 401/422 garantizan que no se creó un cargo; el resto de 4xx se deja ambiguo de forma conservadora. Además, la fila del plan menciona WireMock, mientras que la instrucción específica de esta tarea prohíbe agregarlo; seguí la instrucción específica y usé `HttpServer` en pruebas.
