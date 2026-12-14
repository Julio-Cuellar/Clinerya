package com.jclinical.payments.domain.account;

import java.util.Objects;
import java.util.UUID;

/**
 * Cuenta de Pey de una clínica (una por clínica). Es la cuenta en la que se acredita el cobro CoDi
 * (hipótesis I7: Clinerya no custodia fondos).
 *
 * <p>No contiene secretos: la API key y el secreto del webhook de la clínica viven cifrados aparte
 * (puerto {@code ClinicPeyCredentialsPort}); la llave en claro se maneja con {@code PeyApiKey}.
 *
 * @param clinicId          clínica propietaria; id de correlación, sin FK (regla 1.6)
 * @param peyAccountRef     identificador de la cuenta en Pey (opcional: {@code null} = se emite sin {@code bankAccountId}
 *                          y Pey usa la cuenta CoDi de la API key); si existe: no vacío, sin espacios en los extremos, máx. 100
 * @param cashBankAccountId id de la cuenta bancaria CoDi en Accounting; B10 lo envía para que el ingreso
 *                          no se cargue a «Bancos» genérico y se pueda conciliar
 * @param active            si es {@code false} la cuenta no puede emitir cobros
 */
public record ClinicPeyAccount(UUID clinicId, String peyAccountRef, UUID cashBankAccountId, boolean active) {

    private static final int MAX_ACCOUNT_REF = 100;

    public ClinicPeyAccount {
        Objects.requireNonNull(clinicId, "La clínica es obligatoria");
        Objects.requireNonNull(cashBankAccountId, "La cuenta bancaria de caja es obligatoria");
        if (peyAccountRef != null && (peyAccountRef.isBlank() || !peyAccountRef.equals(peyAccountRef.strip())
                || peyAccountRef.length() > MAX_ACCOUNT_REF)) {
            throw new IllegalArgumentException(
                    "La cuenta de Pey no puede ser vacía, llevar espacios en los extremos ni pasar de "
                            + MAX_ACCOUNT_REF + " caracteres");
        }
    }
}
