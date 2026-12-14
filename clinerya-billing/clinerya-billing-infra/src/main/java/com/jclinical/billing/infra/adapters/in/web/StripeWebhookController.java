package com.jclinical.billing.infra.adapters.in.web;

import com.jclinical.billing.infra.adapters.out.stripe.StripeSignatureVerifier;
import com.jclinical.billing.infra.config.StripeWebhookProcessor;
import com.jclinical.billing.infra.config.WebhookResult;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receptor de webhooks de Stripe. Es público (sin sesión): lo protege la firma sobre el cuerpo
 * crudo. Nunca se confía en el cuerpo antes de verificarla.
 */
@RestController
@RequestMapping("/api/v1/billing")
@ConditionalOnProperty(name = "app.billing.stripe.enabled", havingValue = "true")
public class StripeWebhookController {

    private static final Logger log = LoggerFactory.getLogger(StripeWebhookController.class);

    private final StripeSignatureVerifier verifier;
    private final StripeWebhookProcessor processor;

    public StripeWebhookController(StripeSignatureVerifier verifier, StripeWebhookProcessor processor) {
        this.verifier = verifier;
        this.processor = processor;
    }

    /**
     * Recibe un webhook de Stripe. Primero verifica la firma sobre el cuerpo sin modificar (400 si no es
     * válida); después lo procesa de forma idempotente, así que un reenvío responde 200 sin aplicarse otra vez.
     *
     * @param rawPayload cuerpo exacto recibido, necesario para validar la firma
     * @param signature  cabecera {@code Stripe-Signature}
     */
    @PostMapping("/webhook")
    public ResponseEntity<Map<String, String>> receive(
            @RequestBody String rawPayload,
            @RequestHeader(value = "Stripe-Signature", required = false) String signature) {
        if (!verifier.verify(rawPayload, signature)) {
            log.warn("Webhook de Stripe rechazado: firma invalida");
            return ResponseEntity.badRequest().body(Map.of("message", "Firma invalida."));
        }
        try {
            WebhookResult result = processor.process(rawPayload);
            return ResponseEntity.ok(Map.of("status", result.name()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("message", "Evento mal formado."));
        }
    }
}
