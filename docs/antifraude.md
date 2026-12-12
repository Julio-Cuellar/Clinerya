# Servicio antifraude

## Orden de despliegue

1. Configurar en el gestor de secretos el token actual (`ANTIFRAUD_SERVICE_TOKEN`); durante una rotación, configurar también el token anterior. No compartir el secreto HMAC `patientHmac` con este servicio.
2. Desplegar primero Payments con la cola durable `payments.fraud.assessment.requested`, bindeada al routing key `fraud.assessment.requested`, la ruta de salida `fraud.assessment.completed` y el exchange configurado en `ANTIFRAUD_EXCHANGE`. El worker consulta la cola y el exchange en modo pasivo: no declara topología.
3. Iniciar `antifraud` y `antifraud-worker`; comprobar `/health/live` y `/health/ready` dentro de la red privada.
4. Configurar B5 para llamar `POST /internal/v1/assessments/pre-qr` con `Authorization: Bearer <token>`. Durante la rotación, el token actual y el anterior son válidos; retirar el anterior al terminar la ventana acordada.
5. Habilitar el productor POST de Payments y verificar las confirmaciones del broker y el ACK posterior del mensaje de entrada antes de habilitar cobros.

PRE_QR es síncrono y su readiness no depende de RabbitMQ. El endpoint de salud no publica mensajes ni verifica el broker.

El worker exige `RABBITMQ_URL` y `ANTIFRAUD_EXCHANGE`. `clinerya-antifraud/compose.antifraud.yml` (el `docker-compose.yml` del proyecto está en `.gitignore`; integrar sus servicios allí al desplegar) exige además `ANTIFRAUD_SERVICE_TOKEN`; `clinerya-antifraud/antifraud.env.example` contiene solo marcadores y valores de ejemplo.

El worker evalúa cada entrega hasta cuatro publicaciones con confirmación obligatoria: reintenta errores de publicación con backoff de 250 ms, 1 s y 4 s. Una entrada inválida se rechaza sin reencolar y un fallo persistente de publicación se rechaza después de agotar los reintentos; la cola Java debe tener DLX y binding de DLQ. La publicación confirmada precede siempre al ACK de entrada. Si el ACK se pierde después de publicar, RabbitMQ puede redeliver el comando; la salida conserva `eventId = UUIDv5(namespace, correlationEventId)`, por lo que los consumidores deben deduplicar `fraud.assessment.completed` por `eventId` (entrega at-least-once, sin transacción distribuida).

`GET /internal/metrics` expone métricas Prometheus de evaluaciones por etapa/decisión, histograma PRE_QR, mensajes enviados a DLQ y errores por categoría segura. Requiere el mismo bearer token actual/anterior que PRE_QR. Los logs de worker solo emiten un evento fijo; no incluyen body, ids, importes ni datos de paciente.

El replay operativo se hace desde la DLQ por el equipo de operación: publicar el mensaje original en la cola de entrada conserva su `eventId` y produce el mismo identificador UUIDv5 de salida. No publicar el cuerpo en logs ni editar sus campos durante el replay.

No desplegar ni construir imágenes como parte de la tarea de desarrollo.
