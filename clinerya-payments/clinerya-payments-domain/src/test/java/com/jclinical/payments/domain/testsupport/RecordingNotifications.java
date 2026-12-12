package com.jclinical.payments.domain.testsupport;

import com.jclinical.payments.domain.review.CaseNotificationPort;
import com.jclinical.payments.domain.review.ReviewCaseType;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Notificaciones de prueba: guarda (clinicId, caseId, tipo). */
public class RecordingNotifications implements CaseNotificationPort {

    public record Sent(UUID clinicId, UUID caseId, ReviewCaseType type) { }

    public final List<Sent> sent = new ArrayList<>();

    @Override
    public void caseOpened(UUID clinicId, UUID caseId, ReviewCaseType type) {
        sent.add(new Sent(clinicId, caseId, type));
    }
}
