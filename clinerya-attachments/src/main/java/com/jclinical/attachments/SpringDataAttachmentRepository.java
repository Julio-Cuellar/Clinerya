package com.jclinical.attachments;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface SpringDataAttachmentRepository extends JpaRepository<AttachmentEntity, UUID> {

    List<AttachmentEntity> findByPatientIdAndClinicIdAndElementIdOrderByCreatedAtAsc(UUID patientId, UUID clinicId, String elementId);

    List<AttachmentEntity> findByPatientIdAndElementIdOrderByCreatedAtAsc(UUID patientId, String elementId);

    Optional<AttachmentEntity> findByIdAndPatientId(UUID id, UUID patientId);

    /** Bytes almacenados por la clinica, para el limite del plan. */
    @Query("select coalesce(sum(a.sizeBytes), 0) from AttachmentEntity a where a.clinicId = :clinicId")
    long sumSizeBytesByClinicId(@Param("clinicId") UUID clinicId);

    /**
     * Bloqueo asesor por clinica, liberado al terminar la transaccion: serializa las subidas
     * simultaneas para que la suma de bytes no se rebase entre la medicion y el guardado.
     */
    @Query(value = "select 1 from (select pg_advisory_xact_lock(:key)) as locked", nativeQuery = true)
    int lockClinicStorage(@Param("key") long key);
}
