package com.jclinical.billing.infra.adapters.out.stripe;

import com.stripe.exception.StripeException;
import com.stripe.model.Invoice;
import com.stripe.model.billingportal.Session;
import com.stripe.param.InvoiceListParams;
import com.stripe.net.RequestOptions;
import com.stripe.param.billingportal.SessionCreateParams;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Implementación real contra la API de Stripe. La clave viaja por petición, no en estado global. */
public class StripeApiGateway implements StripeGateway {

    private static final Logger log = LoggerFactory.getLogger(StripeApiGateway.class);

    private final String secretKey;
    private final CheckoutParamsFactory paramsFactory;

    public StripeApiGateway(String secretKey, CheckoutParamsFactory paramsFactory) {
        this.secretKey = secretKey;
        this.paramsFactory = paramsFactory;
    }

    @Override
    public String createCheckoutUrl(CheckoutCommand command, String idempotencyKey) {
        try {
            return com.stripe.model.checkout.Session.create(paramsFactory.create(command), options(idempotencyKey)).getUrl();
        } catch (StripeException ex) {
            // Solo el codigo: el mensaje de Stripe puede citar datos del cliente.
            log.error("Stripe rechazo la creacion del Checkout: code={}", ex.getCode());
            throw new IllegalStateException("No se pudo iniciar el pago con Stripe. Intenta de nuevo.");
        }
    }

    @Override
    public String createPortalUrl(String stripeCustomerId, String returnUrl) {
        try {
            SessionCreateParams params = SessionCreateParams.builder()
                    .setCustomer(stripeCustomerId)
                    .setReturnUrl(returnUrl)
                    .build();
            return Session.create(params, options(null)).getUrl();
        } catch (StripeException ex) {
            log.error("Stripe rechazo la sesion del portal: code={}", ex.getCode());
            throw new IllegalStateException("No se pudo abrir el portal de facturacion. Intenta de nuevo.");
        }
    }

    @Override
    public List<InvoiceSummary> listInvoices(String stripeCustomerId) {
        try {
            InvoiceListParams params = InvoiceListParams.builder().setCustomer(stripeCustomerId).setLimit(24L).build();
            return Invoice.list(params, options(null)).getData().stream()
                    .filter(invoice -> !"draft".equals(invoice.getStatus()))
                    .map(InvoiceSummary::from)
                    .toList();
        } catch (StripeException ex) {
            log.error("Stripe rechazo la consulta de facturas: code={}", ex.getCode());
            throw new IllegalStateException("No se pudo consultar el historial de facturacion. Intenta de nuevo.");
        }
    }

    private RequestOptions options(String idempotencyKey) {
        RequestOptions.RequestOptionsBuilder builder = RequestOptions.builder().setApiKey(secretKey);
        if (idempotencyKey != null) {
            builder.setIdempotencyKey(idempotencyKey);
        }
        return builder.build();
    }
}
