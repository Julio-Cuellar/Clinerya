# Informe de ejecución — W2-L1 K6–K8 Antifraude

## 1. Tareas completadas y commit

- **K6 / CLINYA-70:** worker Python consume pasivamente `payments.fraud.assessment.requested`, aísla JSON/modelos inválidos con `reject(requeue=False)`, reintenta fallos de publicación hasta 4 veces con backoff 250 ms / 1 s / 4 s, publica con confirmación obligatoria y hace ACK solo después de confirmar. El replay produce el `eventId` UUIDv5 estable de contrato.
- **K7 / CLINYA-71:** endpoint Prometheus `GET /internal/metrics` protegido por bearer token actual/anterior. Expone contadores de evaluaciones por etapa/decisión, histograma de latencia PRE_QR, DLQ y errores por categoría segura. Logs worker contienen eventos fijos sin payload ni PII.
- **K8 / CLINYA-72:** pruebas Python de salidas POST contra las fixtures compartidas (todos los campos salvo `evaluatedAt`, generado por ejecución), round-trip camelCase/centavos, y prueba Java de `clinerya-payments-infra` que consume las mismas fixtures, valida DTOs estrictos e incluye el campo `amountCents` entero.
- **Commit:** no creado. La instrucción específica de agente Luna dice dejar los cambios sin commit para que el orquestador los registre.

## 2. Pruebas

- **RED inicial:** desde `clinerya-antifraud`, `/tmp/claude-1000/s/705651762048/scratchpad/venv-antifraud/bin/pytest -q --tb=short` — 37 passed, 4 failed. Evidencia: `/internal/metrics` devolvía 404; mensaje venenoso propagaba `ValidationError` sin DLQ. Una de las 4 fallas fue del doble de prueba (todavía no había API `asyncio.sleep` importada en worker); se corrigió al implementar backoff.
- **GREEN Python final:** `/tmp/claude-1000/s/705651762048/scratchpad/venv-antifraud/bin/pytest -q --cov=antifraud --cov-report=term-missing` — **46 passed, 0 failed**, cobertura total **99 %**; `worker.py` 95 %, `metrics.py` 100 %, `api.py` 100 %.
- **GREEN Java K8:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-payments/clinerya-payments-infra -am -Dtest=FraudAssessmentContractTest -Dsurefire.failIfNoSpecifiedTests=false` — **4 tests, 0 failures, 0 errors, 0 skipped**.
- **GREEN arquitectura:** `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 MAVEN_OPTS=-Xmx768m; mvn -o test -pl clinerya-app -am -Dtest='*ArchTest' -Dsurefire.failIfNoSpecifiedTests=false` — BUILD SUCCESS; `PaymentsIsolationArchTest` 4, `AutomationIsolationArchTest` 4, `PermissionEnforcementArchTest` 2; 10 pruebas, sin fallos.

## 3. No ejecutado / límites

- No se ejecutó RabbitMQ real ni replay real de DLQ porque el entorno no tiene Docker/broker. IT-02/04/06 requieren broker y despliegue de topología: reentrega/replay, confirm/mandatory/return y fail-closed/alarma de indisponibilidad. Los doubles cubren rechazo, reintentos, orden publish-confirm→ACK y topología pasiva.
- No se validó el formato Prometheus con servidor scrape real; el endpoint y las series se probaron vía ASGI.
- No existe transacción atómica entre publicación RabbitMQ y ACK. Si el proceso cae tras la publicación confirmada y antes del ACK, el mensaje puede publicarse otra vez al redelivery; `eventId = UUIDv5(namespace, correlationEventId)` permanece estable y los consumidores deben deduplicar por `eventId`. Esto evita efectos duplicados, pero no garantiza una sola publicación física.

## 4. Contratos para otros agentes

- Cola de entrada pasiva: `payments.fraud.assessment.requested`; routing key de entrada `fraud.assessment.requested`.
- Routing key de salida: `fraud.assessment.completed`; evento `AssessmentCompleted.eventId = UUIDv5(namespace, correlationEventId)`.
- Endpoint de métricas: `GET /internal/metrics`, `Authorization: Bearer <ANTIFRAUD_SERVICE_TOKEN>`; también acepta durante la rotación `ANTIFRAUD_SERVICE_TOKEN_PREVIOUS`.
- Series: `antifraud_evaluations_total{stage,decision}`, histograma `antifraud_pre_qr_latency_seconds`, `antifraud_dlq_total`, `antifraud_errors_total{kind}`. No incluir IDs ni labels variables de pacientes.
- Contrato conserva camelCase, `extra='forbid'`, montos enteros en centavos y HMAC/vector UUIDv5 existentes.

## 5. Archivos fuera de alcance

Ninguno. Cambios acotados al worker/API y tests Python, prueba de fixtures Java solicitada, guía de operación y este informe.

## 6. Discrepancias / dudas para el orquestador

1. La idempotencia persistente de K6 queda implementada como identidad de evento determinista y deduplicación por consumidores. Para prometer que ni siquiera se publica dos veces `completed` haría falta un inbox/outbox durable o coordinación transaccional con RabbitMQ, no disponible en el servicio Python actual ni autorizada como dependencia/infra nueva.
2. La topología Java `FraudAssessmentTopology` tiene DLQ declarada con routing keys `payments.fraud.assessment.requested.dead` y `payments.fraud.assessment.completed.dead`; `EventQueues` de B15 usa la clave original. Debe confirmarse qué topología se despliega para asegurar que `reject(requeue=False)` siempre enruta a una DLQ y evitar DLQs duplicadas.
3. §9 del plan dice Python pasivo / Java declara, ahora probado con el nombre que declara Java (`payments.fraud.assessment.requested`). Se conserva la routing key de contrato `fraud.assessment.requested`.
