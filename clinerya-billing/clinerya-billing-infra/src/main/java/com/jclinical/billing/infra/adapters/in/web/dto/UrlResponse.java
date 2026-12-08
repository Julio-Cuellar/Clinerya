package com.jclinical.billing.infra.adapters.in.web.dto;

/** URL de Stripe (Checkout o portal de facturación) a la que el frontend redirige al titular. */
public record UrlResponse(String url) {
}
