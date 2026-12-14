package com.jclinical.automation.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Solicitud de cita que un paciente hizo por chat y que solo el medico asignado puede resolver.
 * Inmutable: cada respuesta produce una copia nueva. {@code holdId} es el cupo apartado original;
 * {@code proposedOptions} los cupos que el medico propuso, cada uno con su propio apartado.
 */
public record AppointmentRequest(
        UUID id,
        UUID clinicId,
        UUID conversationId,
        UUID patientId,
        String patientName,
        String patientPhone,
        UUID doctorStaffId,
        String doctorName,
        LocalDateTime start,
        LocalDateTime end,
        UUID holdId,
        Status status,
        List<ProposedOption> proposedOptions,
        UUID appointmentId,
        String rejectionReason,
        LocalDateTime createdAt,
        LocalDateTime respondedAt,
        /** Cita que esta solicitud reemplaza (reprogramar); null en una solicitud nueva. */
        UUID replacesAppointmentId,
        /** Servicio del catalogo de la cita (opcional). */
        UUID serviceId,
        /** Cota de pago (I12): instante UTC = {@code expires_at} del apartado, sin margen; null fuera del anticipo. */
        Instant validUntil,
        /** TRUE cuando un evento de pago se aplico al intento activo; el barrido solo toma las FALSE (M5). */
        boolean paymentEventAdopted,
        /** Intent de Payments vigente (correlativo, sin FK); null hasta que el primer evento lo asocia. */
        UUID activeIntentId,
        /** Numero monotonico del intento activo; 0 antes del primer intento (C-4). */
        int activeAttempt,
        /** Anticipo exigido en centavos de MXN; null si no hay anticipo. */
        Long depositCents
) {
    /** Solicitud sin datos de anticipo (todo el comportamiento anterior al plan de pagos). */
    public AppointmentRequest(UUID id, UUID clinicId, UUID conversationId, UUID patientId, String patientName,
                              String patientPhone, UUID doctorStaffId, String doctorName, LocalDateTime start,
                              LocalDateTime end, UUID holdId, Status status, List<ProposedOption> proposedOptions,
                              UUID appointmentId, String rejectionReason, LocalDateTime createdAt, LocalDateTime respondedAt,
                              UUID replacesAppointmentId, UUID serviceId) {
        this(id, clinicId, conversationId, patientId, patientName, patientPhone, doctorStaffId, doctorName, start, end, holdId,
                status, proposedOptions, appointmentId, rejectionReason, createdAt, respondedAt, replacesAppointmentId, serviceId,
                null, false, null, 0, null);
    }

    public AppointmentRequest(UUID id, UUID clinicId, UUID conversationId, UUID patientId, String patientName,
                              String patientPhone, UUID doctorStaffId, String doctorName, LocalDateTime start,
                              LocalDateTime end, UUID holdId, Status status, List<ProposedOption> proposedOptions,
                              UUID appointmentId, String rejectionReason, LocalDateTime createdAt, LocalDateTime respondedAt,
                              UUID replacesAppointmentId) {
        this(id, clinicId, conversationId, patientId, patientName, patientPhone, doctorStaffId, doctorName, start, end, holdId,
                status, proposedOptions, appointmentId, rejectionReason, createdAt, respondedAt, replacesAppointmentId, null);
    }

    public AppointmentRequest(UUID id, UUID clinicId, UUID conversationId, UUID patientId, String patientName,
                              String patientPhone, UUID doctorStaffId, String doctorName, LocalDateTime start,
                              LocalDateTime end, UUID holdId, Status status, List<ProposedOption> proposedOptions,
                              UUID appointmentId, String rejectionReason, LocalDateTime createdAt, LocalDateTime respondedAt) {
        this(id, clinicId, conversationId, patientId, patientName, patientPhone, doctorStaffId, doctorName, start, end, holdId,
                status, proposedOptions, appointmentId, rejectionReason, createdAt, respondedAt, null, null);
    }


    /** Plazo del medico para responder y del paciente para elegir una opcion propuesta. */
    public static final Duration RESPONSE_WINDOW = Duration.ofHours(24);

    public enum Status {
        /** Esperando al medico. */
        PENDING,
        /** El medico propuso otros horarios; esperando al paciente. */
        OPTIONS_PROPOSED,
        BOOKED,
        REJECTED,
        /** El paciente no quiso ninguna de las opciones propuestas. */
        DECLINED,
        EXPIRED,
        /**
         * El medico acepto y el anticipo esta pendiente: no existe cita hasta {@code payment.codi.confirmed}.
         * Su vencimiento lo decide el predicado unico de I12, no la ventana de 24 h.
         */
        AWAITING_PAYMENT,
        /** El cobro fallo con seguridad (sin cargo): el paciente puede reintentar mientras el horario siga libre. */
        PAYMENT_FAILED,
        /** El pago se confirmo pero no se pudo agendar: terminal; lo cierra B11 con un caso. */
        PAYMENT_BOOKING_FAILED
    }

    public record ProposedOption(UUID holdId, LocalDateTime start, LocalDateTime end) {}

    public AppointmentRequest {
        proposedOptions = proposedOptions == null ? List.of() : List.copyOf(proposedOptions);
    }

    public boolean isOverdueAt(LocalDateTime now) {
        return switch (status) {
            case PENDING -> !createdAt.plus(RESPONSE_WINDOW).isAfter(now);
            case OPTIONS_PROPOSED -> !respondedAt.plus(RESPONSE_WINDOW).isAfter(now);
            default -> false;
        };
    }

    public AppointmentRequest booked(UUID newAppointmentId, LocalDateTime now) {
        requireStatus(Status.PENDING, Status.OPTIONS_PROPOSED);
        return copy(Status.BOOKED, proposedOptions, newAppointmentId, rejectionReason, respondedAt == null ? now : respondedAt);
    }

    public AppointmentRequest rejected(String reason, LocalDateTime now) {
        return copy(Status.REJECTED, proposedOptions, appointmentId, reason, now);
    }

    public AppointmentRequest optionsProposed(List<ProposedOption> options, LocalDateTime now) {
        return copy(Status.OPTIONS_PROPOSED, options, appointmentId, rejectionReason, now);
    }

    public AppointmentRequest declined() {
        return copy(Status.DECLINED, proposedOptions, appointmentId, rejectionReason, respondedAt);
    }

    public AppointmentRequest expired() {
        return copy(Status.EXPIRED, proposedOptions, appointmentId, rejectionReason, respondedAt);
    }

    /**
     * Entrada a AWAITING_PAYMENT (C-3/C-5): fija el apartado vigente y su horario, el anticipo y la cota de pago,
     * y reinicia el intento (activeAttempt = 0, sin intent, sin evento adoptado, C-4). Las opciones propuestas
     * se limpian; {@code respondedAt} conserva el instante de la respuesta del medico si ya existia.
     *
     * @param depositCents anticipo en centavos de MXN, positivo
     * @param validUntil cota de pago en UTC (= vigencia del apartado, I12)
     */
    public AppointmentRequest awaitingPayment(UUID chosenHoldId, LocalDateTime newStart, LocalDateTime newEnd,
                                              long depositCents, Instant validUntil, LocalDateTime now) {
        requireStatus(Status.PENDING, Status.OPTIONS_PROPOSED);
        Objects.requireNonNull(validUntil, "validUntil");
        if (depositCents <= 0) {
            throw new IllegalArgumentException("El anticipo debe ser positivo.");
        }
        return new AppointmentRequest(id, clinicId, conversationId, patientId, patientName, patientPhone, doctorStaffId,
                doctorName, newStart, newEnd, chosenHoldId, Status.AWAITING_PAYMENT, List.of(), appointmentId,
                rejectionReason, createdAt, respondedAt == null ? now : respondedAt, replacesAppointmentId, serviceId,
                validUntil, false, null, 0, depositCents);
    }

    /**
     * Un evento de pago se aplico al intento activo (adopcion, vinculo o coincidencia): fija el intent y el numero de
     * intento y marca {@code paymentEventAdopted = TRUE}, de modo que el barrido ya no la toma (I12/C-4).
     */
    public AppointmentRequest paymentEventApplied(UUID intentId, int attempt) {
        requireStatus(Status.AWAITING_PAYMENT, Status.PAYMENT_FAILED);
        return payment(status, holdId, validUntil, true, intentId, attempt, appointmentId, respondedAt);
    }

    /**
     * El cobro fallo con seguridad (A4): {@code AWAITING_PAYMENT -> PAYMENT_FAILED}. Retira {@code activeIntentId}
     * pero conserva {@code activeAttempt} (monotonico), de modo que un {@code failed} tardio de un intento anterior es
     * un no-op. El evento se cuenta como aplicado.
     */
    public AppointmentRequest paymentFailed(int attempt) {
        requireStatus(Status.AWAITING_PAYMENT);
        return payment(Status.PAYMENT_FAILED, holdId, validUntil, true, null, attempt, appointmentId, respondedAt);
    }

    /**
     * Reintento de pago (A4/A6): {@code PAYMENT_FAILED -> AWAITING_PAYMENT} con el hold nuevo, la cota de pago nueva, el
     * intent propuesto por Automation y {@code activeAttempt = attempt}; {@code payment_event_adopted} vuelve a FALSE.
     * El horario ({@code start}/{@code end}) y el anticipo se conservan.
     *
     * @param proposedIntentId id que Payments usara para el intent nuevo; puede ser null solo en pruebas de vinculo
     */
    public AppointmentRequest paymentRetry(UUID newHoldId, Instant newValidUntil, UUID proposedIntentId, int attempt) {
        requireStatus(Status.PAYMENT_FAILED);
        if (attempt <= activeAttempt) {
            throw new IllegalArgumentException("El número del reintento debe ser mayor que el intento activo.");
        }
        Objects.requireNonNull(newHoldId, "newHoldId");
        Objects.requireNonNull(newValidUntil, "newValidUntil");
        return payment(Status.AWAITING_PAYMENT, newHoldId, newValidUntil, false, proposedIntentId, attempt, appointmentId,
                respondedAt);
    }

    /**
     * El pago confirmado se convirtio en cita (A5): {@code -> BOOKED}. Conserva {@code activeIntentId} (el intent pagado)
     * para que un {@code confirmed} repetido con otro eventId sea un no-op idempotente, y apunta {@code holdId} al
     * apartado realmente reservado.
     */
    public AppointmentRequest bookedByPayment(UUID reservedHoldId, UUID newAppointmentId, UUID intentId, int attempt,
                                              LocalDateTime now) {
        requireStatus(Status.AWAITING_PAYMENT, Status.PAYMENT_FAILED);
        return payment(Status.BOOKED, reservedHoldId, validUntil, true, intentId, attempt, newAppointmentId,
                respondedAt == null ? now : respondedAt);
    }

    /**
     * El pago se confirmo pero la agenda rechazo la cita (A5): {@code -> PAYMENT_BOOKING_FAILED}, terminal; lo cierra B11
     * con un caso. Conserva el intent pagado.
     */
    public AppointmentRequest paymentBookingFailed(UUID intentId, int attempt) {
        requireStatus(Status.AWAITING_PAYMENT, Status.PAYMENT_FAILED);
        return payment(Status.PAYMENT_BOOKING_FAILED, holdId, validUntil, true, intentId, attempt, appointmentId, respondedAt);
    }

    private void requireStatus(Status... allowed) {
        for (Status candidate : allowed) {
            if (status == candidate) {
                return;
            }
        }
        throw new IllegalStateException("La transición no está permitida desde " + status + ".");
    }

    private AppointmentRequest payment(Status newStatus, UUID newHoldId, Instant newValidUntil, boolean adopted,
                                       UUID intentId, int attempt, UUID newAppointmentId, LocalDateTime newRespondedAt) {
        return new AppointmentRequest(id, clinicId, conversationId, patientId, patientName, patientPhone, doctorStaffId,
                doctorName, start, end, newHoldId, newStatus, proposedOptions, newAppointmentId, rejectionReason, createdAt,
                newRespondedAt, replacesAppointmentId, serviceId, newValidUntil, adopted, intentId, attempt, depositCents);
    }

    private AppointmentRequest copy(Status newStatus, List<ProposedOption> options, UUID newAppointmentId,
                                    String reason, LocalDateTime newRespondedAt) {
        return new AppointmentRequest(id, clinicId, conversationId, patientId, patientName, patientPhone,
                doctorStaffId, doctorName, start, end, holdId, newStatus, options, newAppointmentId, reason,
                createdAt, newRespondedAt, replacesAppointmentId, serviceId, validUntil, paymentEventAdopted,
                activeIntentId, activeAttempt, depositCents);
    }
}
