package com.jclinical.payments.infra.adapters.in.web;

import com.jclinical.payments.domain.webhook.PeyWebhookService;
import com.jclinical.payments.domain.webhook.WebhookOutcome;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
 * <p>Nunca se registra el cuerpo: solo el {@code webhook-id} y el resultado.
 */
@RestController
@RequestMapping("/api/v1/public/payments/pey")
public class PeyWebhookController {

    private static final Logger log = LoggerFactory.getLogger(PeyWebhookController.class);
    private static final int MAX_BODY_BYTES = 256 * 1024;

    private final PeyWebhookService service;

    public PeyWebhookController(PeyWebhookService service) {
        this.service = service;
    }

    @PostMapping("/webhook")
    public ResponseEntity<Map<String, Object>> receive(
            HttpServletRequest request,
            @RequestHeader(value = "webhook-id", required = false) String webhookId,
            @RequestHeader(value = "webhook-timestamp", required = false) String webhookTimestamp,
            @RequestHeader(value = "webhook-signature", required = false) String webhookSignature) throws IOException {
        byte[] rawBody = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (rawBody.length > MAX_BODY_BYTES) {
            log.warn("Webhook de Pey rechazado: el cuerpo supera el tamaño permitido");
            return errorResponse(HttpStatus.PAYLOAD_TOO_LARGE,
                    "El cuerpo del webhook supera el tamaño permitido.");
        }

        WebhookOutcome outcome = service.receive(webhookId, webhookTimestamp, webhookSignature, rawBody);
        if (outcome.accepted()) {
            log.info("Webhook de Pey {} recibido: {}", webhookId, outcome);
            return ResponseEntity.ok(Map.of("status", (Object) outcome.name()));
        }
        log.warn("Webhook de Pey {} rechazado: {}", webhookId, outcome);
        return switch (outcome) {
            case NOT_CONFIGURED -> errorResponse(HttpStatus.SERVICE_UNAVAILABLE,
                    "Webhook de Pey no configurado.");
            case REJECTED_MISSING_HEADERS -> errorResponse(HttpStatus.BAD_REQUEST,
                    "Faltan cabeceras del webhook.");
            case REJECTED_INVALID_PAYLOAD -> errorResponse(HttpStatus.BAD_REQUEST,
                    "El cuerpo del webhook contiene caracteres no permitidos.");
            default -> errorResponse(HttpStatus.UNAUTHORIZED, "Firma inválida o vencida.");
        };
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
