# Informe de ejecución — CLINYA-53-k1-k5-antifraud

## Tareas completadas

- **K1 / CLINYA-53:** servicio FastAPI con bearer token obligatorio y rotación actual/anterior, modelos Pydantic `extra="forbid"`, `/health/live`, `/health/ready` independientes de RabbitMQ y logs JSON con campos seguros fijos.
- **K2 / CLINYA-54:** evaluadores puros PRE_QR y POST_WEBHOOK, importes enteros en centavos, umbrales globales y precedencia de pago tardío frente a hold vencido.
- **K3 / CLINYA-61:** `POST /internal/v1/assessments/pre-qr`, autenticación, respuesta de contrato y `assessmentId = uuid5(namespace, requestId)`.
- **K4 / CLINYA-62:** `antifraud.Dockerfile`, servicios API/worker en `clinerya-antifraud/compose.antifraud.yml`, `clinerya-antifraud/antifraud.env.example` (el compose y `.env.example` raíz están en `.gitignore`), workflow pytest y guía de despliegue.
- **K5 / CLINYA-63:** worker aio-pika en modo pasivo; publica `fraud.assessment.completed` con confirmación y `mandatory=true`, `eventId` UUIDv5 determinista y ACK posterior a la publicación.
- **Commit:** no creado. `git add` requiere escribir el índice Git compartido fuera de las rutas escribibles y la solicitud de elevación fue rechazada; cambios listos para que el orquestador los registre en el commit único.

## Pruebas

- **RED:** desde `clinerya-antifraud`, `/tmp/claude-1000/s/705651762048/scratchpad/venv-antifraud/bin/pytest -q --tb=short` — 3 errores de colección (`ModuleNotFoundError: No module named 'antifraud'`), por ausencia inicial de la implementación.
- **GREEN final:** desde `clinerya-antifraud`, `/tmp/claude-1000/s/705651762048/scratchpad/venv-antifraud/bin/pytest -q --cov=antifraud --cov-report=term-missing` — **36 passed, 0 failed; cobertura total 99 % y worker 90 %**.
- La suite verifica fixtures PRE/POST, vector HMAC, límites de score, token actual/anterior, rechazo de campos extra, respuesta HTTP, logs sin PII/secretos, publicación obligatoria y ACK posterior, además de consumo pasivo con dobles.

## No ejecutado

- No se probó contra RabbitMQ real ni se ejecutaron pruebas de integración de broker; el entorno de la tarea pide dobles y no se proporcionó broker.
- No se construyeron imágenes ni se desplegó el servicio, conforme a las instrucciones de K4.
- El venv tiene pytest, FastAPI, Pydantic, httpx y aio-pika, pero no `pip`; las versiones disponibles se consultaron mediante metadata y quedaron fijadas en `requirements*.txt`.
- La prueba HTTP usa `httpx.ASGITransport`; `TestClient` de la combinación instalada de Starlette/httpx se quedó bloqueado en la llamada de prueba, por lo que no se usó en la suite final.

## Contratos para otros agentes

- API síncrona: `POST /internal/v1/assessments/pre-qr`, `Authorization: Bearer <token>`; token requerido. Durante rotación acepta `ANTIFRAUD_SERVICE_TOKEN` y `ANTIFRAUD_SERVICE_TOKEN_PREVIOUS`.
- Cola de entrada `fraud.assessment.requested`; ruta de salida `fraud.assessment.completed`. Java declara exchange y colas; Python los consulta con `ensure=False`.
- UUID namespace congelado: `7c9e6679-7425-40de-944b-e07fc1f90ae7`; PRE usa `uuid5(namespace, requestId)` y POST usa `uuid5(namespace, correlationEventId)`.
- Los centavos conservan `long`/entero; el vector de prueba `patientHmac` del contrato pasa. El secreto HMAC no se carga en el servicio.

## Lagunas y discrepancias

- La fila de §8 del plan menciona `patient_hmac_kid` en el contrato, pero no aparece en README, schemas ni fixtures congelados. No añadí el campo ni edité el contrato.
- El contrato no fija el nombre del exchange RabbitMQ; el worker lo exige mediante `ANTIFRAUD_EXCHANGE`, y la guía deja su declaración al lado Java.
- El contrato tampoco fija todos los pesos/cortes: se aplicaron los valores que se pueden leer de las fixtures (mismatch 100, unpaid 45, late 55); para `MAX_REISSUES_EXCEEDED` y webhook duplicado se eligió el mínimo de BLOCK (70), y para hold vencido sin pago tardío el mínimo de REVIEW (40). `maxReissues` cuenta reemisiones además del intento inicial y la elegibilidad tardía usa solo `paidAt` frente a `intentExpiresAt`.
- Siguen sin regla implementada por falta de umbral contractual: `EXCESSIVE_EXPIRED_HOLDS_7D`, `CLINIC_VELOCITY_SPIKE`, `AMOUNT_OUTLIER_HIGH`, `NEW_PATIENT_HIGH_AMOUNT` y `HIGH_PATIENT_PAYMENT_FREQ_24H`. Se debe acordar sus umbrales/pesos antes de activarlos.

## Alcance del worktree

Solo se añadieron los archivos de `clinerya-antifraud/`, los artefactos K4, `docs/antifraude.md` y este informe. No se tocaron archivos fuera del alcance ni el contrato congelado.
