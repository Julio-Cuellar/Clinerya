package com.jclinical.billing.infra.adapters.out.stripe;

import com.jclinical.billing.domain.stripe.SubscriptionStatePort;
import java.util.List;

/** Salida hacia Stripe. Separada de la implementación para poder probar el flujo sin red. */
public interface StripeGateway extends SubscriptionStatePort {

    /** @return la URL de Stripe Checkout donde el titular paga o inicia la prueba */
    String createCheckoutUrl(CheckoutCommand command, String idempotencyKey);

    /** @return la URL del portal del cliente para cambiar tarjeta o cancelar */
    String createPortalUrl(String stripeCustomerId, String returnUrl);

    /** @return las facturas del cliente en Stripe, de la más reciente a la más antigua (sin borradores) */
    List<InvoiceSummary> listInvoices(String stripeCustomerId);
}
