package com.jclinical.core.events;

public final class DomainEventRoutingKeys {

    private DomainEventRoutingKeys() {
    }

    public static final String DOMAIN_EVENTS_EXCHANGE = "jclinical.domain.events";
    public static final String DEAD_LETTER_EXCHANGE = "jclinical.dlx";

    public static final String CONSUMPTION_RECONCILED = "consumption.reconciled";
    public static final String MATERIAL_RESERVATION_REQUESTED = "material.reservation.requested";
    public static final String MATERIAL_RESERVATION_RELEASED = "material.reservation.released";
    public static final String PAYMENT_REGISTERED = "payment.registered";
    public static final String TICKET_VOIDED = "cash.ticket.voided";
    public static final String SUPPLY_WASTED = "supply.wasted";
    public static final String CASH_EXPENSE_REGISTERED = "cash.expense.registered";
    public static final String CASH_EXPENSE_VOIDED = "cash.expense.voided";
    public static final String PURCHASE_ORDER_CREATED = "purchase.order.created";
    public static final String APPOINTMENT_SCHEDULED = "appointment.scheduled";
    public static final String APPOINTMENT_RESCHEDULED = "appointment.rescheduled";
    public static final String APPOINTMENT_CANCELLED = "appointment.cancelled";
    public static final String APPOINTMENT_CONFIRMED = "appointment.confirmed";
    public static final String APPOINTMENT_DELETED = "appointment.deleted";
    public static final String BILLING_INVOICE_PAID = "billing.invoice.paid";
    public static final String BILLING_PAYMENT_FAILED = "billing.invoice.payment_failed";
    public static final String BILLING_ENTITLEMENT_CHANGED = "billing.entitlement.changed";
    public static final String APPOINTMENT_REQUEST_RESOLVED = "appointment.request.resolved";
    public static final String WHATSAPP_MESSAGE_RECEIVED = "whatsapp.message.received";

    // Plan de pagos CLINYA-2 (A4/A5): eventos de Payments hacia Automation y comandos/eventos de vuelta.
    /** H3: Payments acepto la orden de emision y la encolo (aun no hay QR). Consumidor: Automation (progreso al paciente). */
    public static final String PAYMENT_CODI_QUEUED = "payment.codi.queued";
    public static final String PAYMENT_CODI_ISSUED = "payment.codi.issued";
    public static final String PAYMENT_CODI_SUSPENDED = "payment.codi.suspended";
    public static final String PAYMENT_CODI_CONFIRMED = "payment.codi.confirmed";
    public static final String PAYMENT_CODI_FAILED = "payment.codi.failed";
    public static final String PAYMENT_RETRY_REQUESTED = "payment.retry.requested";
    public static final String PAYMENT_RETRY_REJECTED = "payment.retry.rejected";
    /** Pagos digitales F2: el personal pidio reenviar el QR vigente de un intent. Productor: Payments. Consumidor: Automation. */
    public static final String PAYMENT_CODI_RESEND_REQUESTED = "payment.codi.resend.requested";
    /** Pagos digitales F2: Automation informa el resultado de una accion del personal. Productor: Automation. Consumidor: Payments. */
    public static final String PAYMENT_STAFF_ACTION_PROCESSED = "payment.staff_action.processed";
    public static final String APPOINTMENT_BOOKING_FAILED = "appointment.booking.failed";
}
