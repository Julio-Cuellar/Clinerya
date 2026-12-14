package com.jclinical.automation.domain.ports.out;

import com.jclinical.automation.domain.model.AppointmentRequest;
import com.jclinical.automation.domain.model.AppointmentRequest.Status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AppointmentRequestRepositoryPort {

    AppointmentRequest save(AppointmentRequest request);

    Optional<AppointmentRequest> findByIdAndClinicId(UUID requestId, UUID clinicId);

    /** Solicitudes esperando al medico, las mas antiguas primero. */
    List<AppointmentRequest> findPendingByDoctor(UUID clinicId, UUID doctorStaffId);

    /** Solicitudes abiertas cuyo plazo empezo antes de {@code cutoff} (candidatas a vencer). */
    List<AppointmentRequest> findOverdue(LocalDateTime cutoff);

    /**
     * Compare-and-set (I3) de la solicitud: escribe todos los campos mutables de {@code next} solo si la fila
     * sigue en {@code expected} ({@code UPDATE ... WHERE id = ? AND clinic_id = ? AND status = ?}).
     *
     * @return {@code true} solo si actualizo exactamente una fila; quien recibe {@code false} perdio la carrera
     *         y no debe producir efectos.
     */
    boolean compareAndSet(Status expected, AppointmentRequest next);

    /**
     * Compare-and-set de un evento de pago (I3, N-18): como {@link #compareAndSet} pero ademas exige que
     * {@code active_attempt} y {@code active_intent_id} sigan siendo los leidos
     * ({@code active_intent_id IS NOT DISTINCT FROM :esperado}, valido tambien para null). Asi la adopcion, el vinculo y
     * el cierre de un intento compiten con el barrido y con otros eventos por la misma fila y gana uno solo.
     *
     * @return {@code true} solo si actualizo exactamente una fila
     */
    boolean compareAndSetPayment(Status expected, int expectedAttempt, UUID expectedIntentId, AppointmentRequest next);

    /**
     * Solicitudes en AWAITING_PAYMENT que el barrido puede expirar (E10, predicado unico de I12): sin evento de
     * pago adoptado y con {@code valid_until < sweepCutoff}, donde {@code sweepCutoff = ahora - M_barrido}.
     */
    List<AppointmentRequest> findAwaitingPaymentSweepable(Instant sweepCutoff);

    /**
     * CAS del barrido: {@code AWAITING_PAYMENT -> EXPIRED} repitiendo dentro del UPDATE el predicado de I12
     * ({@code payment_event_adopted = FALSE AND valid_until < sweepCutoff}). Si un evento de pago se adopto
     * entre la lectura y el UPDATE, devuelve {@code false}: la solicitud ya no se barre.
     */
    boolean expireIfSweepable(UUID requestId, UUID clinicId, Instant sweepCutoff);
}
