# Servicio antifraude

## Orden de despliegue

1. Configurar en el gestor de secretos el token actual (`ANTIFRAUD_SERVICE_TOKEN`); durante una rotación, configurar también el token anterior. No compartir el secreto HMAC `patientHmac` con este servicio.
2. Desplegar primero Payments con las declaraciones Java de la cola `fraud.assessment.requested`, la ruta de salida `fraud.assessment.completed` y el exchange acordado para ambos eventos. El worker consulta la cola y el exchange en modo pasivo: no declara topología.
3. Iniciar `antifraud` y `antifraud-worker`; comprobar `/health/live` y `/health/ready` dentro de la red privada.
4. Configurar B5 para llamar `POST /internal/v1/assessments/pre-qr` con `Authorization: Bearer <token>`. Durante la rotación, el token actual y el anterior son válidos; retirar el anterior al terminar la ventana acordada.
5. Habilitar el productor POST de Payments y verificar las confirmaciones del broker y el ACK posterior del mensaje de entrada antes de habilitar cobros.

PRE_QR es síncrono y su readiness no depende de RabbitMQ. El endpoint de salud no publica mensajes ni verifica el broker.

El worker exige `RABBITMQ_URL` y `ANTIFRAUD_EXCHANGE`. `clinerya-antifraud/compose.antifraud.yml` (el `docker-compose.yml` del proyecto está en `.gitignore`; integrar sus servicios allí al desplegar) exige además `ANTIFRAUD_SERVICE_TOKEN`; `clinerya-antifraud/antifraud.env.example` contiene solo marcadores y valores de ejemplo.

No desplegar ni construir imágenes como parte de la tarea de desarrollo.
