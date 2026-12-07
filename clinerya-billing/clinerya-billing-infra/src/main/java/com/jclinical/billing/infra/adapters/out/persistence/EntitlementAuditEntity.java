package com.jclinical.billing.infra.adapters.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Fila de {@code billing.entitlement_audit}: un cambio de plan con su actor, motivo y valores anterior y nuevo. */
@Entity
@Table(name = "entitlement_audit", schema = "billing")
@Getter
@Setter
@NoArgsConstructor
public class EntitlementAuditEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "clinic_id", nullable = false)
    private UUID clinicId;

    @Column(name = "from_plan", length = 20)
    private String fromPlan;

    @Column(name = "from_status", length = 20)
    private String fromStatus;

    @Column(name = "to_plan", nullable = false, length = 20)
    private String toPlan;

    @Column(name = "to_status", nullable = false, length = 20)
    private String toStatus;

    @Column(name = "extra_users", nullable = false)
    private int extraUsers;

    @Column(name = "extra_storage_bytes", nullable = false)
    private long extraStorageBytes;

    @Column(name = "actor_user_id")
    private UUID actorUserId;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;
}
