package com.jclinical.payments.infra.adapters.out.persistence;

import com.jclinical.payments.domain.issuance.async.IssuanceReceipt;
import com.jclinical.payments.domain.issuance.async.IssuanceReceiptStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Recibos append-only; la clave única del intent impide reemplazar evidencia de Pey. */
public class JdbcIssuanceReceiptStore implements IssuanceReceiptStore {
    private final JdbcTemplate jdbc;

    public JdbcIssuanceReceiptStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override public SaveResult save(IssuanceReceipt receipt) {
        int rows = jdbc.update("""
                INSERT INTO payments.payment_issuance_receipts
                  (intent_id,charge_id,qr_payload,qr_image_png,conservative_expires_at,received_at,response_hash)
                VALUES (?,?,?,?,?,?,?) ON CONFLICT (intent_id) DO NOTHING
                """, receipt.intentId(), receipt.chargeId(), receipt.qrPayload(), receipt.qrImagePng(),
                Timestamp.from(receipt.conservativeExpiresAt()), Timestamp.from(receipt.receivedAt()), receipt.responseHash());
        if (rows == 1) return SaveResult.SAVED;
        String existing = jdbc.queryForObject("SELECT response_hash FROM payments.payment_issuance_receipts WHERE intent_id=?",
                String.class, receipt.intentId());
        return receipt.responseHash().equalsIgnoreCase(existing) ? SaveResult.DUPLICATE : SaveResult.CONFLICT;
    }

    @Override public Optional<IssuanceReceipt> find(UUID intentId) {
        return jdbc.query("""
                SELECT intent_id,charge_id,qr_payload,qr_image_png,conservative_expires_at,received_at,response_hash
                  FROM payments.payment_issuance_receipts WHERE intent_id=?
                """, (rs, row) -> new IssuanceReceipt(rs.getObject("intent_id", UUID.class), rs.getString("charge_id"),
                rs.getString("qr_payload"), rs.getBytes("qr_image_png"), rs.getTimestamp("conservative_expires_at").toInstant(),
                rs.getTimestamp("received_at").toInstant(), rs.getString("response_hash")), intentId).stream().findFirst();
    }
}
