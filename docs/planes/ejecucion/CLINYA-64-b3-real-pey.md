# W3A: B3 realineado a la API real de Pey (rama CLINYA-64-b3-real-pey)

## 1. Tarea y commit
B3 (puerto `PeyClient` y adaptador `HttpPeyClient`) reescrito contra la especificación OpenAPI real de Pey (2026-10-20). El hash está en el mensaje de entrega del orquestador (`git log -1` de la rama).

Cambios:
- Dominio `com.jclinical.payments.domain.pey`: `PeyClient.getCharge(chargeId, mode)`; `PeyChargeRequest(intentId, amountCents, mode, bankAccountId, concept, expirationSeconds, phoneNumber)` con validaciones en el constructor y sin `idempotencyKey()`; `PeyCharge` (acepta `amountCents` 0 solo para consultas sin monto conocido); nuevo `PeyPayment`; `PeyChargeLookupResult.Found(charge, payments)`.
- Infra `com.jclinical.payments.infra.pey`: `HttpPeyClient` reescrito, nuevo `PeyApi` (constantes documentadas) que reemplaza y borra `PeyApiAssumptions`; `PeyClientConfiguration` actualizada (reloj `Clock.systemUTC()`).

## 2. Pruebas
Comando: `mvn -o test -pl clinerya-payments/clinerya-payments-domain,clinerya-payments/clinerya-payments-infra -am` -> BUILD SUCCESS; infra 116 pruebas, 0 fallos (incluye `HttpPeyClientTest` 22 y `PeyClientContractTest` 10).
Verificación final: `mvn -o test -pl clinerya-app -am -Dtest='*ArchTest,DomainEventTopologyTest' -Dsurefire.failIfNoSpecifiedTests=false` -> 15 pruebas, 0 fallos.
ROJO: `PeyClientContractTest` y `HttpPeyClientTest` escritas primero; ROJO por compilación (el constructor de 7 argumentos, `PeyPayment`, `PeyApi`, `getCharge(String, PeyChargeMode)` y `Found(charge, payments)` no existían). VERDE tras implementar.
Cobertura (jacoco puntual sobre estas pruebas): `HttpPeyClient` 121/127 líneas (95 %), `PeyChargeRequest` 18/18, `PeyCharge` 4/4, `PeyChargeLookupResult.Found` 4/4, `PeyPayment` 3/5.
Las pruebas usan `HttpServer` local que imita la especificación: QR y PUSH correctos; 400/429/401/403 -> `Rejected`; 500/503/502/404/409, timeout, conexión rechazada, cuerpo ilegible y 2xx sin id -> `Unknown` con una sola petición; `Authorization: Bearer` viaja; montos 15000 -> `150`, 1 -> `0.01`, 10050 -> `100.5`; la API key no aparece en logs DEBUG, `toString` ni resultados ni mensajes de excepción; consulta QR (paginación con `nextToken`, solo PAID, centavos exactos, `datePaid` en segundos), consulta PUSH, 404 -> `ConclusiveNotFound`, resto -> `Inconclusive`.

## 3. No ejecutado
- Ninguna llamada a Pey real (Pey solo tiene producción). Los formatos de respuesta se tomaron del JSON de la especificación; no se contrastaron con tráfico real.
- Pruebas con Testcontainers (no corren aquí): no se tocaron ni hacían falta.

## 4. Contratos para otros agentes
```java
PeyChargeResult createCharge(PeyChargeRequest request);              // Accepted | Rejected(reason) | Unknown
PeyChargeLookupResult getCharge(String chargeId, PeyChargeMode mode); // Found(charge, payments) | ConclusiveNotFound | Inconclusive
new PeyChargeRequest(UUID intentId, long amountCents, PeyChargeMode mode, String bankAccountId,
        String concept /*1..40*/, int expirationSeconds /*>=360*/, String phoneNumber /*PUSH 10 digitos; null en QR*/)
PeyCharge(reference /*intentId*/, chargeId, amountCents, expiresAt /*reloj+expiracion; null en consulta*/, qrPayload /*null en PUSH*/)
PeyPayment(transactionId, amountCents, paidAt)
```
Motivos de `Rejected`: `PEY_BAD_REQUEST` (400), `PEY_RATE_LIMITED` (429), `PEY_UNAUTHORIZED` (401/403). Todo lo demás es `Unknown`.
Constructor de `HttpPeyClient`: `(URI baseUri, PeyApiKey apiKey, ObjectMapper mapper, Clock clock, Duration connect, Duration read, Duration total)`.
Decisiones documentadas:
- Consulta `Found`: `reference` = `metadata.externalMetadata.intentId` de la primera transacción que lo traiga; si no, el chargeId. `amountCents` del cobro = monto de la primera transacción (0 si un QR aun no tiene transacciones). `expiresAt` y `qrPayload` = null.
- Consulta QR: lee hasta 5 paginas (100 transacciones) siguiendo `nextToken`; si aun quedan mas, `Inconclusive` (lista incompleta).
- PUSH: el `codiId` de Pey se ignora (el contrato no tiene donde guardarlo).
- Montos fraccionarios de centavo o `datePaid` ausente en una transaccion PAID -> `Inconclusive`.
- Un 404 al emitir es `Unknown` (no prueba que no se creó nada).
- `PeyChargeRequest.toString()` omite el telefono (dato personal).

## 5. Archivos fuera de alcance
Ninguno. Ningun otro modulo usaba `PeyClient`/`PeyChargeRequest` (grep en todo el repo).

## 6. Discrepancias y dudas
- **Comision al pagador**: en la respuesta de `GET /transaction/{id}`, `amount` es el total y puede incluir `amountBreakdown.fee` cobrada al pagador (ejemplo 102.5 = 100 base + 2.5 fee). Se usa `amount` como indica el brief (igual que el lector del webhook B7); si la cuenta tiene comisiones al pagador, el pago no coincidiria con el monto del intent (quedaria como diferencia en el ledger). Conviene confirmar con Pey si la comision aplica a CoDi y si hay que comparar contra `amountBreakdown.base`.
- Un QR emitido con `bankAccountId` omitido usa la cuenta CoDi de la API key; el puerto permite `null` para eso.
