package com.jclinical.messaging.topology;

import com.jclinical.core.events.DomainEventRoutingKeys;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-01 / E14: antes de activar {@code mandatory}, cada routing key publicada tiene un destino conocido
 * (consumidor o buzon {@code domain.unconsumed}). La prueba recorre por reflexion TODAS las constantes de
 * {@link DomainEventRoutingKeys}: agregar una constante sin decidir su destino rompe esta prueba, que es
 * exactamente el aviso que evita un mensaje sin ruta devuelto (y bloqueando) en produccion.
 */
class DomainEventRoutingInventoryTest {

    private static Set<String> routingKeyConstants() throws IllegalAccessException {
        Set<String> keys = new TreeSet<>();
        for (Field field : DomainEventRoutingKeys.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class
                    && !field.getName().endsWith("_EXCHANGE")) {
                keys.add((String) field.get(null));
            }
        }
        return keys;
    }

    @Test
    void everyPublishedRoutingKeyHasAKnownDestination() throws IllegalAccessException {
        Set<String> missing = new TreeSet<>(routingKeyConstants());
        missing.removeAll(DomainEventRoutingInventory.allKnownKeys());

        assertTrue(missing.isEmpty(),
                "Routing keys sin destino en DomainEventRoutingInventory (agregalas a CONSUMED o UNCONSUMED): " + missing);
    }

    @Test
    void theInventoryHasNoStaleExistingKeys() throws IllegalAccessException {
        Set<String> stale = new TreeSet<>(DomainEventRoutingInventory.CONSUMED.keySet());
        stale.addAll(DomainEventRoutingInventory.UNCONSUMED);
        stale.removeAll(routingKeyConstants());

        assertTrue(stale.isEmpty(), "El inventario menciona claves que ya no existen: " + stale);
    }

    @Test
    void aKeyIsNeverBothConsumedAndUnconsumed() {
        Set<String> both = new HashSet<>(DomainEventRoutingInventory.CONSUMED.keySet());
        both.retainAll(DomainEventRoutingInventory.UNCONSUMED);

        assertTrue(both.isEmpty(), both.toString());
    }

    @Test
    void appointmentConfirmedIsTheOnlyKeyWithoutConsumerToday() {
        assertEquals(Set.of(DomainEventRoutingKeys.APPOINTMENT_CONFIRMED), DomainEventRoutingInventory.UNCONSUMED);
    }

    @Test
    void newPaymentFraudAndBookingKeysAreListedWithExactLiteralNames() {
        assertEquals(Set.of(
                "payment.codi.queued", "payment.codi.issued", "payment.codi.suspended", "payment.codi.confirmed", "payment.codi.failed",
                "payment.retry.requested", "payment.retry.rejected",
                "payment.codi.resend.requested", "payment.staff_action.processed"), NewEventRoutingKeys.PAYMENTS);
        assertEquals(Set.of("fraud.assessment.requested", "fraud.assessment.completed",
                "appointment.booking.failed"), NewEventRoutingKeys.OTHER);
        assertTrue(NewEventRoutingKeys.all().stream().noneMatch(k -> k.contains("*") || k.contains("#")),
                "el DLX es direct: solo claves literales");
    }
}
