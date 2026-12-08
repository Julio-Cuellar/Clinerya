package com.jclinical.notifications.domain.service;

import com.jclinical.core.events.BillingEntitlementChangedEvent;
import com.jclinical.core.events.BillingPaymentFailedEvent;
import com.jclinical.notifications.domain.model.Notification;
import com.jclinical.notifications.domain.ports.in.ManageNotificationsUseCase;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BillingNotificationServiceTest {

    private static final UUID CLINIC = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final Instant GRACE_UNTIL = Instant.parse("2026-12-14T18:30:00Z");

    private final RecordingNotifications notifications = new RecordingNotifications();
    private final BillingNotificationService service = new BillingNotificationService(notifications);

    // ---- pago fallido ----

    @Test
    void paymentFailedWarnsTheClinicWithTheGraceDeadline() {
        service.onPaymentFailed(failed("stripe-event:evt_1", "in_1", "PLUS", GRACE_UNTIL));

        ManageNotificationsUseCase.PublishNotificationCommand command = notifications.single();
        assertEquals(CLINIC, command.clinicId());
        assertEquals("BILLING", command.sourceModule());
        assertEquals("payment-failed:in_1", command.sourceKey());
        assertEquals("CRITICAL", command.severity());
        assertEquals("/configuracion", command.actionPath());
        assertTrue(command.message().contains("14/12/2026"), command.message());
        assertTrue(command.message().contains("Plus"), command.message());
        assertEquals(LocalDateTime.parse("2026-12-14T12:30:00"), command.expiresAt());
    }

    @Test
    void paymentFailedWithoutDeadlineStillNotifiesWithoutADate() {
        service.onPaymentFailed(failed("stripe-event:evt_1", "in_1", "PRO", null));

        ManageNotificationsUseCase.PublishNotificationCommand command = notifications.single();
        assertNull(command.expiresAt());
        assertTrue(command.message().contains("Pro"), command.message());
        assertFalse(command.message().contains("/20"), command.message());
    }

    @Test
    void paymentFailedKeyFallsBackToTheSourceEventWhenThereIsNoInvoice() {
        service.onPaymentFailed(failed("stripe-event:evt_9", null, "MAX", GRACE_UNTIL));

        assertEquals("payment-failed:stripe-event:evt_9", notifications.single().sourceKey());
    }

    @Test
    void incompletePaymentFailedEventsAreRejectedAndNothingIsPublished() {
        assertThrows(IllegalArgumentException.class, () -> service.onPaymentFailed(null));
        assertThrows(IllegalArgumentException.class, () -> service.onPaymentFailed(
                new BillingPaymentFailedEvent("e", null, "sub", "in_1", "PLUS", GRACE_UNTIL, Instant.now())));
        assertThrows(IllegalArgumentException.class, () -> service.onPaymentFailed(
                new BillingPaymentFailedEvent("e", CLINIC, "sub", "in_1", " ", GRACE_UNTIL, Instant.now())));
        assertThrows(IllegalArgumentException.class, () -> service.onPaymentFailed(
                new BillingPaymentFailedEvent("e", CLINIC, "sub", "in_1", "GOLD", GRACE_UNTIL, Instant.now())));
        assertThrows(IllegalArgumentException.class, () -> service.onPaymentFailed(
                new BillingPaymentFailedEvent(null, CLINIC, "sub", null, "PLUS", GRACE_UNTIL, Instant.now())));
        assertTrue(notifications.published.isEmpty());
    }

    // ---- cambio de plan ----

    @Test
    void firstActivationAnnouncesThePlan() {
        service.onEntitlementChanged(changed("ev-1", "PRO", "ACTIVE", null, null));

        ManageNotificationsUseCase.PublishNotificationCommand command = notifications.single();
        assertEquals("BILLING", command.sourceModule());
        assertEquals("entitlement:ev-1", command.sourceKey());
        assertEquals("SUCCESS", command.severity());
        assertTrue(command.title().contains("Pro"), command.title());
        assertEquals("/configuracion", command.actionPath());
        assertNull(command.expiresAt());
    }

    @Test
    void paymentAfterGraceOrLapseAnnouncesTheReceivedPayment() {
        service.onEntitlementChanged(changed("ev-1", "PLUS", "ACTIVE", "PLUS", "GRACE"));
        service.onEntitlementChanged(changed("ev-2", "PLUS", "ACTIVE", "PLUS", "LAPSED"));

        assertEquals(2, notifications.published.size());
        notifications.published.forEach(command -> {
            assertEquals("SUCCESS", command.severity());
            assertTrue(command.title().contains("pago"), command.title());
        });
    }

    @Test
    void aPlanChangeMentionsThePreviousAndTheNewPlan() {
        service.onEntitlementChanged(changed("ev-1", "PRO", "ACTIVE", "PLUS", "ACTIVE"));

        ManageNotificationsUseCase.PublishNotificationCommand command = notifications.single();
        assertEquals("SUCCESS", command.severity());
        assertTrue(command.message().contains("Plus") && command.message().contains("Pro"), command.message());
    }

    @Test
    void aLapsedPlanWarnsThatTheClinicIsReadOnly() {
        service.onEntitlementChanged(changed("ev-1", "PLUS", "LAPSED", "PLUS", "GRACE"));

        ManageNotificationsUseCase.PublishNotificationCommand command = notifications.single();
        assertEquals("CRITICAL", command.severity());
        assertTrue(command.message().contains("solo lectura"), command.message());
    }

    @Test
    void enteringGraceDoesNotDuplicateThePaymentFailedNotice() {
        service.onEntitlementChanged(changed("ev-1", "PLUS", "GRACE", "PLUS", "ACTIVE"));

        assertTrue(notifications.published.isEmpty());
    }

    @Test
    void aRenewalWithNoChangeDoesNotNotify() {
        service.onEntitlementChanged(changed("ev-1", "PLUS", "ACTIVE", "PLUS", "ACTIVE"));

        assertTrue(notifications.published.isEmpty());
    }

    @Test
    void incompleteOrUnknownEntitlementEventsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.onEntitlementChanged(null));
        assertThrows(IllegalArgumentException.class,
                () -> service.onEntitlementChanged(changed(null, "PLUS", "ACTIVE", null, null)));
        assertThrows(IllegalArgumentException.class,
                () -> service.onEntitlementChanged(changed("ev-1", null, "ACTIVE", null, null)));
        assertThrows(IllegalArgumentException.class,
                () -> service.onEntitlementChanged(changed("ev-1", "PLUS", null, null, null)));
        assertThrows(IllegalArgumentException.class,
                () -> service.onEntitlementChanged(changed("ev-1", "PLUS", "SUSPENDED", null, null)));
        assertThrows(IllegalArgumentException.class,
                () -> service.onEntitlementChanged(changed("ev-1", "GOLD", "ACTIVE", null, null)));
        assertThrows(IllegalArgumentException.class, () -> service.onEntitlementChanged(
                new BillingEntitlementChangedEvent("ev-1", null, "PLUS", "ACTIVE", null, null, 0, 0L, Instant.now())));
        assertTrue(notifications.published.isEmpty());
    }

    private static BillingPaymentFailedEvent failed(String sourceEventId, String invoiceId, String plan, Instant graceUntil) {
        return new BillingPaymentFailedEvent(sourceEventId, CLINIC, "sub_1", invoiceId, plan, graceUntil,
                Instant.parse("2026-12-07T18:30:00Z"));
    }

    private static BillingEntitlementChangedEvent changed(String sourceEventId, String plan, String status,
                                                          String previousPlan, String previousStatus) {
        return new BillingEntitlementChangedEvent(sourceEventId, CLINIC, plan, status, previousPlan, previousStatus,
                0, 0L, Instant.parse("2026-12-07T18:30:00Z"));
    }

    private static final class RecordingNotifications implements ManageNotificationsUseCase {
        private final List<PublishNotificationCommand> published = new ArrayList<>();

        PublishNotificationCommand single() {
            assertEquals(1, published.size());
            return published.getFirst();
        }

        @Override
        public Notification publish(PublishNotificationCommand command) {
            published.add(command);
            return Notification.builder().id(UUID.randomUUID()).clinicId(command.clinicId()).build();
        }

        @Override
        public NotificationList list(UUID clinicId, UUID actingUserId, boolean unreadOnly, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Notification markRead(UUID clinicId, UUID actingUserId, UUID notificationId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void markAllRead(UUID clinicId, UUID actingUserId) {
            throw new UnsupportedOperationException();
        }
    }
}
