package com.jclinical.billing.infra.adapters.in.web.dto;

/** El cliente solo elige plan y usuarios extra; nunca precios ni montos. */
public record CheckoutRequestBody(String planCode, int extraUsers) {
}
