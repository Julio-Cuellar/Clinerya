package com.jclinical.messaging.topology;

import com.jclinical.core.events.DomainEventRoutingKeys;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Inventario de destino de cada routing key publicada en {@code jclinical.domain.events} (R-01, E14). Con
 * {@code mandatory} activo, un mensaje sin cola enlazada se devuelve y el relay lo trata como fallo; por eso
 * cada clave debe tener un destino conocido ANTES de activarlo:
 * <ul>
 *   <li>{@link #CONSUMED}: tiene al menos una cola de consumidor declarada en el modulo indicado.</li>
 *   <li>{@link #UNCONSUMED}: hoy no tiene consumidor; se enlaza <b>explicitamente</b> a la cola temporal
 *       {@code domain.unconsumed} (TTL 7 dias, longitud maxima, con alerta si tiene mensajes). No se usa
 *       alternate-exchange: dependeria de una politica operativa fuera del repositorio y de redeclarar el
 *       exchange ({@code PRECONDITION_FAILED}).</li>
 *   <li>{@link NewEventRoutingKeys}: claves nuevas con su DLQ declarada aqui y su cola de consumidor a cargo
 *       de B6/B9/A4.</li>
 * </ul>
 * {@code DomainEventRoutingInventoryTest} recorre por reflexion todas las constantes de
 * {@link DomainEventRoutingKeys}: agregar una clave sin registrarla aqui rompe el build. Cuando una clave de
 * {@link #UNCONSUMED} gane consumidor, se mueve a {@link #CONSUMED} (su binding al buzon deja de declararse).
 */
public final class DomainEventRoutingInventory {

    private DomainEventRoutingInventory() {
    }

    /** Clave publicada -> modulo(s) que declaran su cola de consumidor (verificado en los {@code *RabbitConfig}). */
    public static final Map<String, String> CONSUMED = Map.ofEntries(
            Map.entry(DomainEventRoutingKeys.CONSUMPTION_RECONCILED, "accounting"),
            Map.entry(DomainEventRoutingKeys.MATERIAL_RESERVATION_REQUESTED, "inventory"),
            Map.entry(DomainEventRoutingKeys.MATERIAL_RESERVATION_RELEASED, "inventory"),
            Map.entry(DomainEventRoutingKeys.PAYMENT_REGISTERED, "accounting"),
            Map.entry(DomainEventRoutingKeys.TICKET_VOIDED, "accounting"),
            Map.entry(DomainEventRoutingKeys.SUPPLY_WASTED, "accounting"),
            Map.entry(DomainEventRoutingKeys.CASH_EXPENSE_REGISTERED, "accounting"),
            Map.entry(DomainEventRoutingKeys.CASH_EXPENSE_VOIDED, "accounting"),
            Map.entry(DomainEventRoutingKeys.PURCHASE_ORDER_CREATED, "accounting"),
            Map.entry(DomainEventRoutingKeys.APPOINTMENT_SCHEDULED, "automation,integrations"),
            Map.entry(DomainEventRoutingKeys.APPOINTMENT_RESCHEDULED, "automation,integrations"),
            Map.entry(DomainEventRoutingKeys.APPOINTMENT_CANCELLED, "automation,integrations"),
            Map.entry(DomainEventRoutingKeys.APPOINTMENT_DELETED, "automation,integrations"),
            Map.entry(DomainEventRoutingKeys.BILLING_INVOICE_PAID, "accounting"),
            Map.entry(DomainEventRoutingKeys.BILLING_PAYMENT_FAILED, "notifications"),
            Map.entry(DomainEventRoutingKeys.BILLING_ENTITLEMENT_CHANGED, "notifications"),
            Map.entry(DomainEventRoutingKeys.APPOINTMENT_REQUEST_RESOLVED, "automation,payments"),
            Map.entry(DomainEventRoutingKeys.WHATSAPP_MESSAGE_RECEIVED, "automation"));

    /** Claves que hoy no tienen consumidor: se enlazan al buzon {@code domain.unconsumed}. */
    public static final Set<String> UNCONSUMED = Set.of(DomainEventRoutingKeys.APPOINTMENT_CONFIRMED);

    /** Toda clave con destino conocido (consumida, sin consumidor o nueva). */
    public static Set<String> allKnownKeys() {
        Set<String> known = new LinkedHashSet<>(CONSUMED.keySet());
        known.addAll(UNCONSUMED);
        known.addAll(NewEventRoutingKeys.all());
        return known;
    }
}
