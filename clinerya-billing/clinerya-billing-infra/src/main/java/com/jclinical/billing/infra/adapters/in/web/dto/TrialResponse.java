package com.jclinical.billing.infra.adapters.in.web.dto;

/**
 * Si el próximo Checkout de la clínica incluye la prueba de 14 días. Solo la primera suscripción la
 * tiene; la pantalla lo usa para no prometer una prueba que Stripe no va a dar.
 */
public record TrialResponse(boolean available) {
}
