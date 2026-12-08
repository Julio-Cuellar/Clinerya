package com.jclinical.billing.domain.service;

import com.jclinical.billing.domain.model.AssignPlanCommand;
import com.jclinical.billing.domain.model.ClinicEntitlement;
import com.jclinical.billing.domain.model.EntitlementAuditEntry;
import com.jclinical.billing.domain.ports.out.ClinicEntitlementRepositoryPort;
import com.jclinical.billing.domain.ports.out.BillingOutboxPort;
import com.jclinical.billing.domain.ports.out.EntitlementAuditPort;
import com.jclinical.core.events.BillingEntitlementChangedEvent;
import com.jclinical.core.events.DomainEventRoutingKeys;
import com.jclinical.core.plan.ClinicPlanEntitlementPort;
import com.jclinical.core.plan.PlanSnapshot;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lee y cambia el plan de cada clínica. La lectura usa una caché de TTL corto
 * que se invalida al aplicar un cambio. Una clínica sin fila no tiene plan.
 */
public class ClinicPlanService implements ClinicPlanEntitlementPort {

    private final ClinicEntitlementRepositoryPort repository;
    private final EntitlementAuditPort audit;
    private final BillingOutboxPort outbox;
    private final Clock clock;
    private final Duration cacheTtl;
    private final ConcurrentHashMap<UUID, CachedPlan> cache = new ConcurrentHashMap<>();

    public ClinicPlanService(
            ClinicEntitlementRepositoryPort repository,
            EntitlementAuditPort audit,
            BillingOutboxPort outbox,
            Clock clock,
            Duration cacheTtl) {
        this.repository = repository;
        this.audit = audit;
        this.outbox = outbox;
        this.clock = clock;
        this.cacheTtl = cacheTtl;
    }

    @Override
    public Optional<PlanSnapshot> findPlan(UUID clinicId) {
        if (clinicId == null) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        CachedPlan cached = cache.get(clinicId);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.snapshot();
        }
        Optional<PlanSnapshot> loaded = repository.findByClinicId(clinicId).map(ClinicEntitlement::toSnapshot);
        cache.put(clinicId, new CachedPlan(loaded, now.plus(cacheTtl)));
        return loaded;
    }

    /**
     * Fija el plan de una clínica. En una sola operación guarda el plan, deja constancia en la bitácora
     * ({@link EntitlementAuditPort}), encola el evento {@code billing.entitlement.changed} y descarta la
     * entrada de caché de la clínica.
     *
     * @throws IllegalArgumentException si falta la clínica, el plan o su estado, o si algún extra es negativo
     */
    public PlanSnapshot assignPlan(AssignPlanCommand command) {
        validate(command);
        Optional<ClinicEntitlement> previous = repository.findByClinicId(command.clinicId());
        ClinicEntitlement saved = repository.save(new ClinicEntitlement(
                command.clinicId(),
                command.planCode(),
                command.status(),
                command.extraUsers(),
                command.extraStorageBytes()));
        audit.record(new EntitlementAuditEntry(
                command.clinicId(),
                previous.map(ClinicEntitlement::planCode).orElse(null),
                previous.map(ClinicEntitlement::status).orElse(null),
                command.planCode(),
                command.status(),
                command.extraUsers(),
                command.extraStorageBytes(),
                command.actorUserId(),
                command.reason(),
                clock.instant()));
        outbox.enqueue(DomainEventRoutingKeys.BILLING_ENTITLEMENT_CHANGED, new BillingEntitlementChangedEvent(
                UUID.randomUUID().toString(),
                command.clinicId(),
                command.planCode().name(),
                command.status().name(),
                previous.map(entitlement -> entitlement.planCode().name()).orElse(null),
                previous.map(entitlement -> entitlement.status().name()).orElse(null),
                command.extraUsers(),
                command.extraStorageBytes(),
                clock.instant()));
        invalidate(command.clinicId());
        return saved.toSnapshot();
    }

    /** Descarta el plan en caché de la clínica para que la siguiente consulta lea la base de datos. */
    public void invalidate(UUID clinicId) {
        cache.remove(clinicId);
    }

    private static void validate(AssignPlanCommand command) {
        if (command == null || command.clinicId() == null) {
            throw new IllegalArgumentException("La clinica es obligatoria.");
        }
        if (command.planCode() == null || command.status() == null) {
            throw new IllegalArgumentException("El plan y su estado son obligatorios.");
        }
        if (command.extraUsers() < 0 || command.extraStorageBytes() < 0) {
            throw new IllegalArgumentException("Los extras no pueden ser negativos.");
        }
    }

    private record CachedPlan(Optional<PlanSnapshot> snapshot, Instant expiresAt) {
    }
}
