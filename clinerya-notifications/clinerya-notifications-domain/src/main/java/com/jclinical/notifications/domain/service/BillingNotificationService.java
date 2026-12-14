package com.jclinical.notifications.domain.service;

import com.jclinical.core.events.BillingEntitlementChangedEvent;
import com.jclinical.core.events.BillingPaymentFailedEvent;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.notifications.domain.ports.in.ManageNotificationsUseCase;
import com.jclinical.notifications.domain.ports.in.ManageNotificationsUseCase.PublishNotificationCommand;
import com.jclinical.notifications.domain.ports.in.NotifyBillingEventsUseCase;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Traduce los eventos de cobro de Billing en avisos para la clínica. Los avisos son de la clínica, no de una
 * persona, y se identifican con una clave estable para que un reenvío del evento no los duplique.
 */
public class BillingNotificationService implements NotifyBillingEventsUseCase {

    static final String SOURCE_MODULE = "BILLING";
    static final String ACTION_PATH = "/configuracion";
    private static final ZoneId CLINIC_ZONE = ZoneId.of("America/Mexico_City");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT);

    private final ManageNotificationsUseCase notifications;

    public BillingNotificationService(ManageNotificationsUseCase notifications) {
        this.notifications = notifications;
    }

    @Override
    public void onPaymentFailed(BillingPaymentFailedEvent event) {
        if (event == null) {
            throw new IllegalArgumentException("El evento de pago fallido es obligatorio.");
        }
        requireClinic(event.clinicId());
        String plan = planLabel(event.planCode());
        String key = !blank(event.invoiceId()) ? event.invoiceId().trim() : event.sourceEventId();
        if (blank(key)) {
            throw new IllegalArgumentException("El evento de pago fallido no trae factura ni sourceEventId.");
        }
        LocalDateTime deadline = event.graceUntil() == null ? null : local(event.graceUntil());
        String message = deadline == null
                ? "Actualiza tu método de pago para conservar todas las funciones de tu plan " + plan
                        + ". Si no se regulariza, la clínica pasará a modo solo lectura; tus expedientes se conservan."
                : "Actualiza tu método de pago antes del " + DAY.format(deadline) + " para conservar todas las funciones de tu plan "
                        + plan + ". Pasada esa fecha la clínica pasará a modo solo lectura; tus expedientes se conservan.";
        notifications.publish(new PublishNotificationCommand(event.clinicId(), SOURCE_MODULE, "payment-failed:" + key.trim(),
                "CRITICAL", "No pudimos cobrar tu suscripción", message, ACTION_PATH, deadline));
    }

    @Override
    public void onEntitlementChanged(BillingEntitlementChangedEvent event) {
        if (event == null) {
            throw new IllegalArgumentException("El evento de cambio de plan es obligatorio.");
        }
        requireClinic(event.clinicId());
        if (blank(event.sourceEventId())) {
            throw new IllegalArgumentException("El evento de cambio de plan no trae sourceEventId.");
        }
        String plan = planLabel(event.planCode());
        String status = status(event.status());
        String previousStatus = blank(event.previousStatus()) ? null : status(event.previousStatus());
        String key = "entitlement:" + event.sourceEventId().trim();

        switch (status) {
            case "LAPSED" -> publish(event, key, "CRITICAL", "Tu plan de Clinerya venció",
                    "Tu suscripción no está vigente: la clínica está en modo solo lectura. Puedes consultar y exportar toda la "
                            + "información, pero no crear ni editar hasta que renueves tu plan " + plan + ".");
            case "ACTIVE" -> {
                if (previousStatus == null) {
                    publish(event, key, "SUCCESS", "Plan " + plan + " activado",
                            "Tu clínica ya cuenta con el plan " + plan + " con todas sus funciones.");
                } else if (!"ACTIVE".equals(previousStatus)) {
                    publish(event, key, "SUCCESS", "Recibimos tu pago",
                            "Tu plan " + plan + " está activo de nuevo con todas sus funciones.");
                } else if (!blank(event.previousPlanCode()) && !planLabel(event.previousPlanCode()).equals(plan)) {
                    publish(event, key, "SUCCESS", "Tu plan cambió a " + plan,
                            "Pasaste del plan " + planLabel(event.previousPlanCode()) + " al plan " + plan + ".");
                }
                // ACTIVE → ACTIVE del mismo plan es una renovación: el evento no trae los extras anteriores,
                // así que no se puede saber si cambió algo y no se avisa para no repetirlo cada mes.
            }
            default -> {
                // GRACE: el aviso de pago fallido ya informó de la fecha límite.
            }
        }
    }

    private void publish(BillingEntitlementChangedEvent event, String key, String severity, String title, String message) {
        notifications.publish(new PublishNotificationCommand(event.clinicId(), SOURCE_MODULE, key, severity, title,
                message, ACTION_PATH, null));
    }

    private static void requireClinic(Object clinicId) {
        if (clinicId == null) {
            throw new IllegalArgumentException("El evento de facturación no indica la clínica.");
        }
    }

    private static String planLabel(String planCode) {
        String name = ClinicPlanCode.fromText(planCode).name();
        return name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT);
    }

    private static String status(String status) {
        if (blank(status)) {
            throw new IllegalArgumentException("El evento de cambio de plan no trae estado.");
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "ACTIVE", "GRACE", "LAPSED" -> normalized;
            default -> throw new IllegalArgumentException("Estado de plan desconocido: " + status.trim());
        };
    }

    private static LocalDateTime local(Instant instant) {
        return LocalDateTime.ofInstant(instant, CLINIC_ZONE);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
