package com.jclinical.payments.domain.issuance;

import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de lectura propiedad de Automation (A1): Payments pregunta solo con {@code (clinicId, requestId)}; el
 * paciente y su celular no viajan en {@code request.resolved} (I9). El adaptador cruza hacia Automation por el
 * contrato publico de {@code clinerya-core}; Payments no accede a tablas ajenas ni crea claves foraneas (1.6).
 */
public interface PayerContactPort {

    /** @return el paciente de la solicitud, o vacio si la solicitud no existe */
    Optional<PayerContact> find(UUID clinicId, UUID requestId);
}
