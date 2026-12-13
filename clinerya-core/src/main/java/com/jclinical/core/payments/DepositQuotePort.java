package com.jclinical.core.payments;

import java.util.UUID;

/**
 * Puerto público (núcleo compartido) para cotizar el anticipo que exige una clínica. Lo implementa el módulo dueño
 * de la política (Payments) y lo consumen otros módulos (p. ej. Automation) sin depender de las clases internas de
 * Payments (reglas 1.5 y 1.6; I2: el monto sale de la política de la clínica, nunca del LLM).
 */
public interface DepositQuotePort {

    /**
     * Cotiza el anticipo de un servicio. Unidades: centavos enteros de MXN (I1); no usa fechas ni zona horaria.
     * Solo lectura: no escribe nada y, con la misma política y total, devuelve siempre lo mismo (idempotente).
     * <p>
     * Una configuración incompleta o un monto que excede el límite de cobro se devuelven como resultado
     * ({@link DepositQuoteResult.Outcome#NOT_CONFIGURED}, {@link DepositQuoteResult.Outcome#EXCEEDS_LIMIT}), nunca
     * como un monto inventado. Un fallo inesperado (p. ej. la base no responde) se propaga: quien llama no debe
     * interpretarlo como «sin anticipo».
     *
     * @param clinicId          clínica
     * @param serviceTotalCents total del servicio en centavos ({@code >= 0}); lo aporta el catálogo, nunca el LLM
     * @throws IllegalArgumentException si el total es negativo o desborda el cálculo
     */
    DepositQuoteResult quote(UUID clinicId, long serviceTotalCents);
}
