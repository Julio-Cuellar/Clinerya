package com.jclinical.payments.domain.pey;

import com.jclinical.payments.domain.account.PeyAccountNotConfiguredException;

import java.util.UUID;

/**
 * Entrega el {@link PeyClient} de una clínica: el que lleva SU API key. Payments nunca usa una key global.
 */
public interface PeyClientProvider {

    /**
     * @return el cliente de la clínica (puede reutilizarse mientras no cambie su API key)
     * @throws PeyAccountNotConfiguredException si la clínica no tiene API key guardada; no se llamó a Pey
     */
    PeyClient forClinic(UUID clinicId);

    /** Descarta el cliente en caché de la clínica; llamar al cambiar o borrar su API key. */
    void invalidate(UUID clinicId);
}
