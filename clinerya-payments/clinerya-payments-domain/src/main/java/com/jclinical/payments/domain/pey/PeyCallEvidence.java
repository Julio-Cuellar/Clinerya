package com.jclinical.payments.domain.pey;

import java.time.Instant;
import java.util.UUID;

/**
 * Evidencia durable, SIN datos sensibles, de UNA llamada a la API de Pey. Existe porque el portal de Pey no muestra todas
 * las consultas hechas con la clave de la clínica: Clinerya debe poder explicar cada intento por sí misma.
 * Nunca contiene la clave, el QR, el chargeId completo ni el cuerpo íntegro de una respuesta.
 *
 * @param id             id de la evidencia
 * @param clinicId       clínica dueña de la clave usada
 * @param intentId       intent asociado, o {@code null} en consultas por chargeId
 * @param operation      operación llamada
 * @param startedAt      instante UTC de inicio
 * @param durationMs     duración en milisegundos
 * @param httpStatus     código HTTP, o {@code null} si no hubo respuesta
 * @param outcome        resultado normalizado
 * @param causeCode      {@code PEY_BAD_REQUEST}, {@code PEY_RATE_LIMITED}, {@code PEY_SERVER_ERROR}, {@code PEY_UNAUTHORIZED},
 *                       {@code PEY_TIMEOUT}, {@code PEY_IO_ERROR}, {@code PEY_INTERRUPTED}, {@code PEY_UNREADABLE_2XX},
 *                       {@code PEY_OTHER_STATUS} o {@code null} si fue exitosa
 * @param errorExcerpt   cuerpo de error de Pey ya redactado, una línea, máx. 300 caracteres, o {@code null}
 * @param responseFields nombres (nunca valores) de los campos de primer nivel de un 2xx ilegible, máx. 500, o {@code null}
 * @param exceptionType  nombre simple del tipo de excepción si no hubo respuesta, o {@code null}
 * @param chargeRefLast4 últimos 4 caracteres del chargeId, o {@code null}
 */
public record PeyCallEvidence(UUID id, UUID clinicId, UUID intentId, Operation operation, Instant startedAt, long durationMs,
                              Integer httpStatus, Outcome outcome, String causeCode, String errorExcerpt,
                              String responseFields, String exceptionType, String chargeRefLast4) {

    /** Operación de Pey. */
    public enum Operation { CREATE_QR, CREATE_PUSH, LOOKUP_QR, LOOKUP_TX }

    /** Resultado normalizado de la llamada. */
    public enum Outcome { ACCEPTED, REJECTED, UNKNOWN, FOUND, NOT_FOUND, INCONCLUSIVE }
}
