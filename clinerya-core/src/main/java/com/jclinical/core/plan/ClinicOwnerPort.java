package com.jclinical.core.plan;

import java.util.Optional;
import java.util.UUID;

/** Identifica al propietario de una clínica, quien no consume cupo de usuarios del plan. */
public interface ClinicOwnerPort {

    Optional<UUID> findOwnerUserId(UUID clinicId);
}
