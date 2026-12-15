package com.jclinical.cash.infra.adapters.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "cash_codi_qr_intents", schema = "cash")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CodiQrIntentEntity {

    @Id
    private UUID id;

    @Column(name = "clinic_id", nullable = false, updatable = false)
    private UUID clinicId;

    @Column(name = "ticket_id", nullable = false, updatable = false)
    private UUID ticketId;

    @Column(name = "staff_id", nullable = false)
    private UUID staffId;

    @Column(name = "bank_account_id", nullable = false)
    private UUID bankAccountId;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "pey_qr_id", nullable = false, length = 160)
    private String peyQrId;

    @Column(name = "qr_string", nullable = false, columnDefinition = "text")
    private String qrString;

    @Column(name = "qr_image_base64", columnDefinition = "text")
    private String qrImageBase64;

    @Column(nullable = false, length = 24)
    private String status;

    @Column(name = "transaction_id", length = 160)
    private String transactionId;

    @Column(name = "transaction_ids", columnDefinition = "text")
    private String transactionIds;

    @Column(name = "review_reason", length = 500)
    private String reviewReason;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
