package com.jclinical.payments.infra.adapters.in.web;

import com.jclinical.payments.domain.webhook.PeyWebhookService;
import com.jclinical.payments.domain.webhook.WebhookOutcome;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Webhook público de Pey (CLINYA-60, B7). Sin sesión: lo protege la firma Standard Webhooks sobre el
 * cuerpo crudo ({@code byte[]}, sin que Spring lo reinterprete). Responde 200 en cuanto la
 * notificación queda guardada en la bandeja; el procesamiento ocurre después.
 *
 * <p>Solo registra el resultado. El cuerpo, la clave de URL y las cabeceras se tratan como datos sensibles.
 */
@RestController
@RequestMapping(PeyWebhookController.BASE_PATH)
public class PeyWebhookController {

    static final String BASE_PATH = "/api/v1/public/payments/pey";
    private static final Logger log = LoggerFactory.getLogger(PeyWebhookController.class);
    private static final int MAX_BODY_BYTES = 256 * 1024;

    private final PeyWebhookService service;

    public PeyWebhookController(PeyWebhookService service) {
        this.service = service;
    }

    /**
     * Guarda un aviso firmado por la clínica y responde antes de procesar el cobro. La bandeja deduplica reintentos.
     *
     * @param webhookTimestamp fecha firmada de envío en segundos desde el epoch UTC
     */
    @PostMapping("/webhook/{webhookKey}")
    public ResponseEntity<Map<String, Object>> receive(
            @PathVariable("webhookKey") String webhookKey,
            HttpServletRequest request,
            @RequestHeader(value = "webhook-id", required = false) String webhookId,
            @RequestHeader(value = "webhook-timestamp", required = false) String webhookTimestamp,
            @RequestHeader(value = "webhook-signature", required = false) String webhookSignature) throws IOException {
        return receiveRequest(webhookKey, request, webhookId, webhookTimestamp, webhookSignature);
    }

    private ResponseEntity<Map<String, Object>> receiveRequest(
            String webhookKey, HttpServletRequest request, String webhookId,
            String webhookTimestamp, String webhookSignature) throws IOException {
        byte[] rawBody = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (rawBody.length > MAX_BODY_BYTES) {
            log.warn("Webhook de Pey rechazado: el cuerpo supera el tamaño permitido");
            return errorResponse(HttpStatus.PAYLOAD_TOO_LARGE,
                    "El cuerpo del webhook supera el tamaño permitido.");
        }

        WebhookOutcome outcome = webhookKey == null
                ? service.receive(webhookId, webhookTimestamp, webhookSignature, rawBody)
                : service.receive(webhookKey, webhookId, webhookTimestamp, webhookSignature, rawBody);
        if (outcome.accepted()) {
            log.info("Webhook de Pey recibido: {}", outcome);
            return ResponseEntity.ok(Map.of("status", (Object) outcome.name()));
        }
        log.warn("Webhook de Pey rechazado: {}", outcome);
        return switch (outcome) {
            case UNKNOWN_KEY -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("status", 404, "error", "Not Found", "message", "No encontrado."));
            case NOT_CONFIGURED -> errorResponse(HttpStatus.SERVICE_UNAVAILABLE,
                    "Webhook de Pey no configurado.");
            case REJECTED_MISSING_HEADERS -> errorResponse(HttpStatus.BAD_REQUEST,
                    "Faltan cabeceras del webhook.");
            case REJECTED_INVALID_PAYLOAD -> errorResponse(HttpStatus.BAD_REQUEST,
                    "El cuerpo del webhook contiene caracteres no permitidos.");
            default -> errorResponse(HttpStatus.UNAUTHORIZED, "Firma inválida o vencida.");
        };
    }

    /**
     * Ruta global para avisos firmados con el secreto de entorno. Registra la entrega idempotente sin clínica.
     *
     * @deprecated Usar {@link PeyWebhookController} con la clave de URL de la clínica.
     */
    @Deprecated
    @RestController
    @RequestMapping(BASE_PATH)
    @Conditional(LegacySecretConfigured.class)
    public static class Legacy {

        private final PeyWebhookController controller;

        public Legacy(PeyWebhookController controller) {
            this.controller = controller;
        }

        /**
         * Recibe un aviso global, con fecha firmada en segundos desde el epoch UTC.
         *
         * @deprecated Usar el POST con la clave de la clínica.
         */
        @Deprecated
        @PostMapping("/webhook")
        public ResponseEntity<Map<String, Object>> receive(
                HttpServletRequest request,
                @RequestHeader(value = "webhook-id", required = false) String webhookId,
                @RequestHeader(value = "webhook-timestamp", required = false) String webhookTimestamp,
                @RequestHeader(value = "webhook-signature", required = false) String webhookSignature) throws IOException {
            return controller.receiveRequest(null, request, webhookId, webhookTimestamp, webhookSignature);
        }
    }

    static class LegacySecretConfigured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return StringUtils.hasText(context.getEnvironment().getProperty("app.payments.pey.webhook.secret"));
        }
    }

    private static ResponseEntity<Map<String, Object>> errorResponse(HttpStatus status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
