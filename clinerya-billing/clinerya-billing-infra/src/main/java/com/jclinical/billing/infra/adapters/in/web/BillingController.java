package com.jclinical.billing.infra.adapters.in.web;

import com.jclinical.billing.domain.stripe.SubscriptionRecord;
import com.jclinical.billing.domain.stripe.SubscriptionRepositoryPort;
import com.jclinical.billing.infra.adapters.in.web.dto.CheckoutRequestBody;
import com.jclinical.billing.infra.adapters.in.web.dto.TrialResponse;
import com.jclinical.billing.infra.adapters.in.web.dto.UrlResponse;
import com.jclinical.billing.infra.adapters.out.stripe.CheckoutCommand;
import com.jclinical.billing.infra.adapters.out.stripe.InvoiceSummary;
import com.jclinical.billing.infra.adapters.out.stripe.StripeGateway;
import com.jclinical.core.plan.ClinicOwnerPort;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.infra.security.CurrentUserResolver;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Inicio de pago y portal del cliente. Solo el titular de la clínica puede pagar o administrar
 * la suscripción. Que el titular vuelva de Checkout no concede nada: el plan solo se activa
 * cuando llega {@code invoice.paid} verificado por el webhook.
 */
@RestController
@RequestMapping("/api/v1/clinics/{clinicId}/billing")
@ConditionalOnProperty(name = "app.billing.stripe.enabled", havingValue = "true")
public class BillingController {

    private final StripeGateway gateway;
    private final SubscriptionRepositoryPort subscriptions;
    private final ClinicOwnerPort owners;
    private final CurrentUserResolver currentUserResolver;
    private final String frontendBaseUrl;

    public BillingController(
            StripeGateway gateway,
            SubscriptionRepositoryPort subscriptions,
            ClinicOwnerPort owners,
            CurrentUserResolver currentUserResolver,
            @Value("${app.frontend-base-url}") String frontendBaseUrl) {
        this.gateway = gateway;
        this.subscriptions = subscriptions;
        this.owners = owners;
        this.currentUserResolver = currentUserResolver;
        this.frontendBaseUrl = frontendBaseUrl;
    }

    /**
     * Crea la sesión de Stripe Checkout del plan elegido (solo el titular). La prueba de 14 días se incluye
     * únicamente si la clínica nunca tuvo una suscripción. El plan no se activa aquí: lo hace el webhook
     * {@code invoice.paid}.
     *
     * @param idempotencyKey clave opcional para que un reintento no cree otra sesión; se genera una si falta
     * @return la URL de Stripe a la que se redirige al titular
     */
    @PostMapping("/checkout")
    public ResponseEntity<UrlResponse> checkout(
            @PathVariable UUID clinicId,
            @RequestBody CheckoutRequestBody body,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        requireOwner(clinicId);
        CheckoutCommand command = new CheckoutCommand(clinicId, ClinicPlanCode.fromText(body.planCode()), body.extraUsers(), body.storageGib(),
                trialAvailable(clinicId));
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? UUID.randomUUID().toString() : idempotencyKey.trim();
        return ResponseEntity.ok(new UrlResponse(gateway.createCheckoutUrl(command, key)));
    }

    /** Si el próximo Checkout incluye la prueba de 14 días: solo antes de la primera suscripción de la clínica. */
    @GetMapping("/trial")
    public ResponseEntity<TrialResponse> trial(@PathVariable UUID clinicId) {
        requireOwner(clinicId);
        return ResponseEntity.ok(new TrialResponse(trialAvailable(clinicId)));
    }

    private boolean trialAvailable(UUID clinicId) {
        return subscriptions.findByClinicId(clinicId).isEmpty();
    }

    /**
     * Abre el portal de facturación de Stripe (solo el titular) para cambiar de plan, actualizar la tarjeta
     * o cancelar. Los cambios llegan después por webhook.
     *
     * @throws IllegalStateException si la clínica todavía no tiene una suscripción en Stripe
     */
    @PostMapping("/portal")
    public ResponseEntity<UrlResponse> portal(@PathVariable UUID clinicId) {
        requireOwner(clinicId);
        String customerId = subscriptions.findByClinicId(clinicId)
                .map(SubscriptionRecord::customerId)
                .orElseThrow(() -> new IllegalStateException("La clinica aun no tiene una suscripcion en Stripe."));
        String returnUrl = (frontendBaseUrl.endsWith("/") ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1) : frontendBaseUrl)
                + "/configuracion";
        return ResponseEntity.ok(new UrlResponse(gateway.createPortalUrl(customerId, returnUrl)));
    }

    /** Historial de facturación: solo el titular, y vacío mientras la clínica no tenga cliente en Stripe. */
    @GetMapping("/invoices")
    public ResponseEntity<List<InvoiceSummary>> invoices(@PathVariable UUID clinicId) {
        requireOwner(clinicId);
        List<InvoiceSummary> history = subscriptions.findByClinicId(clinicId)
                .map(SubscriptionRecord::customerId)
                .map(gateway::listInvoices)
                .orElse(List.of());
        return ResponseEntity.ok(history);
    }

    private void requireOwner(UUID clinicId) {
        User user = currentUserResolver.getCurrentUser();
        boolean isOwner = owners.findOwnerUserId(clinicId).filter(owner -> owner.equals(user.getId())).isPresent();
        if (!isOwner) {
            throw new ClinicAccessDeniedException("Solo el titular de la clinica puede administrar el pago.");
        }
    }
}
