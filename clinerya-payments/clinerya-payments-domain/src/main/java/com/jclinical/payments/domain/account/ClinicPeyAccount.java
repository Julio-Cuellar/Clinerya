package com.jclinical.payments.domain.account;

import java.util.Objects;
import java.util.UUID;

/**
 * Cuenta de Pey de una clínica (una por clínica). Es la cuenta en la que se acredita el cobro CoDi
 * (hipótesis I7: Clinerya no custodia fondos).
 *
 * <p>No contiene la llave de Pey: {@code apiKeyRef} es solo una referencia (nombre o ruta en el
 * almacén de secretos) y nunca el secreto. La llave en claro se maneja con {@code PeyApiKey}.
 *
 * @param clinicId          clínica propietaria; id de correlación, sin FK (regla 1.6)
 * @param peyAccountRef     identificador de la cuenta en Pey (no vacío, sin espacios en los extremos, máx. 100)
 * @param cashBankAccountId id de la cuenta bancaria CoDi en Accounting; B10 lo envía para que el ingreso
 *                          no se cargue a «Bancos» genérico y se pueda conciliar
 * @param apiKeyRef         referencia a la llave de Pey (opcional, máx. 200); nunca el secreto
 * @param active            si es {@code false} la cuenta no puede emitir cobros
 */
public record ClinicPeyAccount(UUID clinicId, String peyAccountRef, UUID cashBankAccountId,
                               String apiKeyRef, boolean active) {

    private static final int MAX_ACCOUNT_REF = 100;
    private static final int MAX_KEY_REF = 200;

    public ClinicPeyAccount {
        Objects.requireNonNull(clinicId, "La clínica es obligatoria");
        Objects.requireNonNull(peyAccountRef, "La cuenta de Pey es obligatoria");
        Objects.requireNonNull(cashBankAccountId, "La cuenta bancaria de caja es obligatoria");
        if (peyAccountRef.isBlank() || !peyAccountRef.equals(peyAccountRef.strip())
                || peyAccountRef.length() > MAX_ACCOUNT_REF) {
            throw new IllegalArgumentException(
                    "La cuenta de Pey no puede ser vacía, llevar espacios en los extremos ni pasar de "
                            + MAX_ACCOUNT_REF + " caracteres");
        }
        if (apiKeyRef != null && (apiKeyRef.isBlank() || apiKeyRef.length() > MAX_KEY_REF)) {
            throw new IllegalArgumentException(
                    "La referencia de la llave no puede ser vacía ni pasar de " + MAX_KEY_REF + " caracteres");
        }
    }
}
