package com.jclinical.billing.infra.adapters.out.stripe;

import com.jclinical.billing.infra.adapters.in.web.PlanCatalogFactory;
import com.stripe.param.checkout.SessionCreateParams;

/**
 * Arma la sesión de Checkout con precios definidos en el servidor (price_data en MXN, sin IVA),
 * prueba de 14 días y tarjeta obligatoria. El plan, los usuarios extra y el almacenamiento extra viajan como metadatos de la
 * suscripción para que {@code invoice.paid} sepa qué activar.
 */
public class CheckoutParamsFactory {

    static final long TRIAL_DAYS = 14L;

    private final String frontendBaseUrl;

    public CheckoutParamsFactory(String frontendBaseUrl) {
        this.frontendBaseUrl = frontendBaseUrl.endsWith("/")
                ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1)
                : frontendBaseUrl;
    }

    /**
     * Arma la sesión de Checkout en modo suscripción: precio del plan, usuarios y almacenamiento extra, y la
     * metadata que luego permite enlazar la suscripción con la clínica. Solo agrega la prueba de 14 días si
     * {@link CheckoutCommand#withTrial()} es verdadero.
     */
    public SessionCreateParams create(CheckoutCommand command) {
        SessionCreateParams.SubscriptionData.Builder subscriptionData = SessionCreateParams.SubscriptionData.builder()
                .putMetadata("clinicId", command.clinicId().toString())
                .putMetadata("planCode", command.planCode().name())
                .putMetadata("extraUsers", Integer.toString(command.extraUsers()))
                .putMetadata("extraStorageBytes", Long.toString(command.extraStorageBytes()));
        if (command.withTrial()) {
            // La prueba es solo de la primera suscripción; una clínica que ya tuvo una paga desde el inicio.
            subscriptionData.setTrialPeriodDays(TRIAL_DAYS);
        }
        SessionCreateParams.Builder builder = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.SUBSCRIPTION)
                .setPaymentMethodCollection(SessionCreateParams.PaymentMethodCollection.ALWAYS)
                .setClientReferenceId(command.clinicId().toString())
                .setSuccessUrl(frontendBaseUrl + "/configuracion?billing=success&session_id={CHECKOUT_SESSION_ID}")
                .setCancelUrl(frontendBaseUrl + "/configuracion?billing=cancelled")
                .setSubscriptionData(subscriptionData.build())
                .putMetadata("clinicId", command.clinicId().toString())
                .putMetadata("planCode", command.planCode().name())
                .addLineItem(lineItem("Clinerya " + capitalize(command.planCode().name()),
                        PlanCatalogFactory.monthlyPriceMxn(command.planCode()), 1L));
        if (command.extraUsers() > 0) {
            builder.addLineItem(lineItem("Usuario extra", PlanCatalogFactory.extraUserMonthlyMxn(), command.extraUsers()));
        }
        if (command.storageGib() > 0) {
            builder.addLineItem(lineItem("Almacenamiento extra " + command.storageGib() + " GB",
                    PlanCatalogFactory.storagePackageMonthlyMxn(command.storageGib()).orElseThrow(), 1L));
        }
        return builder.build();
    }

    private static SessionCreateParams.LineItem lineItem(String name, int monthlyPriceMxn, long quantity) {
        return SessionCreateParams.LineItem.builder()
                .setQuantity(quantity)
                .setPriceData(SessionCreateParams.LineItem.PriceData.builder()
                        .setCurrency("mxn")
                        .setUnitAmount(monthlyPriceMxn * 100L)
                        .setProductData(SessionCreateParams.LineItem.PriceData.ProductData.builder().setName(name).build())
                        .setRecurring(SessionCreateParams.LineItem.PriceData.Recurring.builder()
                                .setInterval(SessionCreateParams.LineItem.PriceData.Recurring.Interval.MONTH)
                                .build())
                        .build())
                .build();
    }

    private static String capitalize(String text) {
        return text.charAt(0) + text.substring(1).toLowerCase();
    }
}
