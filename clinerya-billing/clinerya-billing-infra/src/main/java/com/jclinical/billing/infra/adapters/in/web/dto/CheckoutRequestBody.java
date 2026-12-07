package com.jclinical.billing.infra.adapters.in.web.dto;

/**
 * El cliente solo elige plan, usuarios extra y paquete de almacenamiento en GB (0 = ninguno);
 * nunca precios ni montos.
 */
public record CheckoutRequestBody(String planCode, int extraUsers, int storageGib) {

    public CheckoutRequestBody(String planCode, int extraUsers) {
        this(planCode, extraUsers, 0);
    }
}
