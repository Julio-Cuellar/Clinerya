package com.jclinical.payments.domain.policy;

import java.util.Optional;
import java.util.UUID;

/** Persistencia de la política de anticipo por clínica ({@code payments.deposit_policies}, M1). */
public interface DepositPolicyPort {

    /**
     * @param clinicId clínica
     * @return su política, o vacío si nunca se configuró (equivale a «sin anticipo»)
     */
    Optional<DepositPolicy> findByClinic(UUID clinicId);

    /**
     * Crea o reemplaza la política de la clínica (una por clínica). Idempotente. Efecto: escribe una
     * fila. Quien guarda debe haber validado {@code qrTtl} contra el máximo de Pey
     * ({@link DepositPolicyService#configure}).
     */
    void save(DepositPolicy policy);
}
