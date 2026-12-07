package com.jclinical.billing.infra.adapters.out.stripe;

/** Salida hacia Stripe. Separada de la implementación para poder probar el flujo sin red. */
public interface StripeGateway {

    /** @return la URL de Stripe Checkout donde el titular paga o inicia la prueba */
    String createCheckoutUrl(CheckoutCommand command, String idempotencyKey);

    /** @return la URL del portal del cliente para cambiar tarjeta o cancelar */
    String createPortalUrl(String stripeCustomerId, String returnUrl);
}
