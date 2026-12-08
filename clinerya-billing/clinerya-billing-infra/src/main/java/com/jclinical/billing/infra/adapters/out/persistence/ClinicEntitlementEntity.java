package com.jclinical.billing.infra.adapters.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Fila de {@code billing.clinic_entitlements}: el plan vigente de una clínica. */
@Entity
@Table(name = "clinic_entitlements", schema = "billing")
@Getter
@Setter
@NoArgsConstructor
public class ClinicEntitlementEntity {

    @Id
    @Column(name = "clinic_id")
    private UUID clinicId;

    @Column(name = "plan_code", nullable = false, length = 20)
    private String planCode;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "extra_users", nullable = false)
    private int extraUsers;

    @Column(name = "extra_storage_bytes", nullable = false)
    private long extraStorageBytes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
