package com.jclinical.payments.infra.adapters.in.web;

import com.jclinical.payments.domain.webhook.PeyWebhookService;
import com.jclinical.payments.domain.webhook.WebhookOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

    private final PeyWebhookService service;

    public PeyWebhookController(PeyWebhookService service) {
        this.service = service;
    }

    @PostMapping("/webhook")
    public ResponseEntity<Map<String, String>> receive(
            @RequestBody(required = false) byte[] rawBody,
            @RequestHeader(value = "webhook-id", required = false) String webhookId,
            @RequestHeader(value = "webhook-timestamp", required = false) String webhookTimestamp,
            @RequestHeader(value = "webhook-signature", required = false) String webhookSignature) {
        WebhookOutcome outcome = service.receive(webhookId, webhookTimestamp, webhookSignature, rawBody);
        if (outcome.accepted()) {
            log.info("Webhook de Pey {} recibido: {}", webhookId, outcome);
            return ResponseEntity.ok(Map.of("status", outcome.name()));
        }
        log.warn("Webhook de Pey {} rechazado: {}", webhookId, outcome);
        return switch (outcome) {
            case NOT_CONFIGURED -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "Webhook de Pey no configurado."));
            case REJECTED_MISSING_HEADERS -> ResponseEntity.badRequest()
                    .body(Map.of("message", "Faltan cabeceras del webhook."));
            default -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Firma invalida o vencida."));
        };
    }
}
