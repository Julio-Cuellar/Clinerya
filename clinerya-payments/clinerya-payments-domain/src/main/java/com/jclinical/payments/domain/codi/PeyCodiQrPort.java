package com.jclinical.payments.domain.codi;


import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.List;
import java.util.UUID;

/** Port reusable for creating fixed-amount CoDi QR codes and checking their payments. */
public interface PeyCodiQrPort {

    CreatedQr createFixedQr(UUID clinicId, CreateQrCommand command);

    /** Returns every confirmed PAID transaction for this QR, including payments on later pages. */
    List<PaidTransaction> findPaidTransactions(UUID clinicId, String peyQrId);

    record CreateQrCommand(BigDecimal amountMxn, String concept, int expirationSeconds, Map<String, Object> metadata) {
        public CreateQrCommand {
            Objects.requireNonNull(amountMxn, "El monto en MXN es obligatorio.");
            if (amountMxn.signum() <= 0) {
                throw new IllegalArgumentException("El monto del QR CoDi debe ser mayor a cero.");
            }
            Objects.requireNonNull(concept, "El concepto del QR CoDi es obligatorio.");
            if (concept.isBlank() || concept.length() > 40) {
                throw new IllegalArgumentException("El concepto del QR CoDi debe tener entre 1 y 40 caracteres.");
            }
            if (expirationSeconds < 360) {
                throw new IllegalArgumentException("La expiración mínima de un QR CoDi es de 360 segundos.");
            }
            if (metadata != null) {
                if (metadata.size() > 50) {
                    throw new IllegalArgumentException("El QR CoDi admite hasta 50 propiedades de metadata.");
                }
                metadata.forEach((key, value) -> {
                    if (key == null || key.length() > 40) {
                        throw new IllegalArgumentException("Cada clave de metadata admite hasta 40 caracteres.");
                    }
                    if (value != null && !(value instanceof String || value instanceof Number || value instanceof Boolean)) {
                        throw new IllegalArgumentException("Los valores de metadata deben ser escalares.");
                    }
                    if (value instanceof String text && text.length() > 500) {
                        throw new IllegalArgumentException("Cada valor de texto en metadata admite hasta 500 caracteres.");
                    }
                });
                metadata = Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
            }
        }
    }

    record CreatedQr(String peyQrId, String qrString, String qrImageBase64) {
        public CreatedQr {
            if (peyQrId == null || peyQrId.isBlank() || qrString == null || qrString.isBlank()) {
                throw new IllegalArgumentException("La respuesta de Pey debe incluir el ID y contenido del QR CoDi.");
            }
        }
    }

    record PaidTransaction(String peyTransactionId, BigDecimal amountMxn) {
        public PaidTransaction {
            if (peyTransactionId == null || peyTransactionId.isBlank()) {
                throw new IllegalArgumentException("La transacción pagada debe incluir su ID de Pey.");
            }
            Objects.requireNonNull(amountMxn, "La transacción pagada debe incluir su monto.");
            if (amountMxn.signum() <= 0) {
                throw new IllegalArgumentException("El monto de la transacción pagada debe ser mayor a cero.");
            }
        }
    }
}
