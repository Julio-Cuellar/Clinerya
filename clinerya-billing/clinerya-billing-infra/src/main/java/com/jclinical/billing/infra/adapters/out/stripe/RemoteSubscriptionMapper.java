package com.jclinical.billing.infra.adapters.out.stripe;

import com.jclinical.billing.domain.stripe.RemoteStatus;
import com.jclinical.billing.domain.stripe.RemoteSubscription;
import com.jclinical.core.plan.ClinicPlanCode;
import com.stripe.model.Invoice;
import com.stripe.model.Subscription;
import java.util.Map;

/** Traduce una suscripción del SDK de Stripe al estado remoto que entiende el dominio. */
final class RemoteSubscriptionMapper {

    private RemoteSubscriptionMapper() {
    }

    static RemoteSubscription from(Subscription subscription) {
        Invoice invoice = subscription.getLatestInvoiceObject();
        String invoiceId = invoice != null ? invoice.getId() : subscription.getLatestInvoice();
        Map<String, String> metadata = subscription.getMetadata() == null ? Map.of() : subscription.getMetadata();
        return new RemoteSubscription(
                subscription.getId(),
                status(subscription.getStatus()),
                invoiceId,
                invoice != null && "paid".equals(invoice.getStatus()),
                plan(metadata.get("planCode")),
                (int) Math.max(0L, number(metadata.get("extraUsers"))),
                Math.max(0L, number(metadata.get("extraStorageBytes"))),
                invoice != null && invoice.getAmountPaid() != null ? Math.max(0L, invoice.getAmountPaid()) : 0L,
                invoice != null ? invoice.getCurrency() : null);
    }

    private static RemoteStatus status(String stripeStatus) {
        if (stripeStatus == null) {
            return RemoteStatus.OTHER;
        }
        return switch (stripeStatus) {
            case "active", "trialing" -> RemoteStatus.HEALTHY;
            case "past_due", "unpaid" -> RemoteStatus.PAST_DUE;
            case "canceled", "incomplete_expired" -> RemoteStatus.CANCELED;
            default -> RemoteStatus.OTHER;
        };
    }

    private static ClinicPlanCode plan(String value) {
        try {
            return value == null ? null : ClinicPlanCode.fromText(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static long number(String value) {
        try {
            return value == null ? 0L : Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }
}
