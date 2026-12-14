package com.jclinical.messaging.alerts;

import java.util.UUID;

/**
 * Salida de alertas operativas de la mensajeria (B15, E14, §9 "perdida de eventos").
 *
 * <p>Las implementaciones no deben recibir ni escribir el contenido de ningun evento: solo identificadores,
 * claves de ruteo, contadores y motivos ya saneados (sin payload, sin PII, sin secretos). La
 * implementacion por defecto escribe una linea estructurada {@code key=value} en ERROR bajo el logger
 * {@value LoggingMessagingAlerts#LOGGER_NAME}, que es el que debe vigilar el monitoreo; una implementacion
 * de metricas (Micrometer) puede reemplazarla como bean sin tocar a los productores.
 */
public interface MessagingAlerts {

    /**
     * Un evento del outbox agoto sus reintentos y quedo apartado ({@code dead_at}). La fila NO se borra: se
     * revisa y se reencola a mano. No es idempotente: se invoca una vez por transicion a dead.
     *
     * @param eventId    id de la fila del outbox.
     * @param routingKey clave de ruteo del evento.
     * @param attempts   fallos acumulados cuando se aparto.
     * @param reason     motivo saneado (clase de error o tipo de fallo; nunca el payload).
     */
    void outboxEventDead(UUID eventId, String routingKey, int attempts, String reason);

    /** Alarma anticipada para ruta critica que agotara sus reintentos si vuelve a fallar. */
    default void outboxCriticalRetry(UUID eventId, String routingKey, int attempts, int maxAttempts,
                                     long backoffSeconds) {
        outboxEventDead(eventId, routingKey, attempts, "critical_retry_before_dead");
    }

    /**
     * Una cola vigilada (DLQ de {@code payment.*}, {@code domain.unconsumed}) tiene mensajes. Solo se llama
     * con {@code depth > 0}; se repite en cada muestreo mientras la cola no se vacie.
     *
     * @param queue nombre de la cola.
     * @param depth numero de mensajes listos en la cola (unidad: mensajes).
     */
    void queueNotEmpty(String queue, int depth);
}
