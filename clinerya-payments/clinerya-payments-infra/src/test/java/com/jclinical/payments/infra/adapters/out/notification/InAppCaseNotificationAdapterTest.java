package com.jclinical.payments.infra.adapters.out.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jclinical.core.notifications.NotificationPublisherPort.NotificationCommand;
import com.jclinical.payments.domain.review.ReviewCaseType;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InAppCaseNotificationAdapterTest {

    private static final UUID CLINIC = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID CASE = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");

    private final List<NotificationCommand> published = new ArrayList<>();
    private final InAppCaseNotificationAdapter adapter = new InAppCaseNotificationAdapter(published::add);

    @Test
    void aNewCaseBecomesOneInAppNotificationForItsClinic() {
        adapter.caseOpened(CLINIC, CASE, ReviewCaseType.AMOUNT_MISMATCH);

        assertEquals(1, published.size());
        NotificationCommand n = published.get(0);
        assertEquals(CLINIC, n.clinicId());
        assertEquals("PAYMENTS", n.sourceModule());
        assertEquals("PAYMENT_CASE_" + CASE, n.sourceKey());
        assertEquals("/solicitudes-de-cita", n.actionPath());
        assertNull(n.expiresAt());
    }

    @Test
    void theSameCaseAlwaysUsesTheSameSourceKeySoRepublishingNeverDuplicates() {
        adapter.caseOpened(CLINIC, CASE, ReviewCaseType.DUPLICATE);
        adapter.caseOpened(CLINIC, CASE, ReviewCaseType.DUPLICATE);

        assertEquals(published.get(0).sourceKey(), published.get(1).sourceKey());
    }

    @Test
    void moneyAtRiskCasesAreCriticalAndInformationalOnesAreWarnings() {
        for (ReviewCaseType type : List.of(ReviewCaseType.SLOT_LOST, ReviewCaseType.AMOUNT_MISMATCH,
                ReviewCaseType.FRAUD_BLOCK)) {
            published.clear();
            adapter.caseOpened(CLINIC, CASE, type);
            assertEquals("CRITICAL", published.get(0).severity(), type.name());
        }
        published.clear();
        adapter.caseOpened(CLINIC, CASE, ReviewCaseType.DUPLICATE);
        assertEquals("WARNING", published.get(0).severity());
    }

    @Test
    void everyCaseTypeHasATitleAndMessageAndNeverCarriesPersonalDataOrIds() {
        for (ReviewCaseType type : ReviewCaseType.values()) {
            published.clear();
            adapter.caseOpened(CLINIC, CASE, type);
            NotificationCommand n = published.get(0);
            assertFalse(n.title().isBlank(), type.name());
            assertFalse(n.message().isBlank(), type.name());
            assertTrue(n.title().length() <= 180, type.name());
            assertFalse(n.message().contains(CASE.toString()), type.name());
            assertFalse(n.message().matches(".*\\d{8,}.*"), type.name());
        }
    }

    @Test
    void aFailingPublisherNeverBreaksTheCaseThatAlreadyOpened() {
        InAppCaseNotificationAdapter failing = new InAppCaseNotificationAdapter(c -> {
            throw new IllegalStateException("notificaciones caidas");
        });

        failing.caseOpened(CLINIC, CASE, ReviewCaseType.LATE);
    }
}
