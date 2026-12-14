package com.jclinical.payments.infra.jobs;

import com.jclinical.payments.domain.jobs.JobsSettings;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentJobsConfigTest {

    private final PaymentJobsConfig config = new PaymentJobsConfig();

    private JobsSettings settings(String orphan, long peyTotalMs, long maxQrSeconds, String unknownReview) {
        return config.jobsSettings(orphan, "PT5M", "PT15M", "PT120S", "PT5M", "PT24H", "PT10M", unknownReview, 50, 20,
                "codi.qr.payment_received", "codi.pn.payment_received", peyTotalMs, maxQrSeconds);
    }

    @Test
    void theConfigurationIsOffByDefaultAndOnlyWhenEnabledIsTrue() {
        ConditionalOnProperty condition = PaymentJobsConfig.class.getAnnotation(ConditionalOnProperty.class);

        assertEquals("app.payments.jobs", condition.prefix());
        assertEquals("enabled", condition.name()[0]);
        assertEquals("true", condition.havingValue());
        assertFalse(condition.matchIfMissing());
    }

    @Test
    void validValuesAreParsedAsIsoDurations() {
        JobsSettings parsed = settings("PT3M", 5_000, 3_600, "PT1H");

        assertEquals(Duration.ofMinutes(3), parsed.orphanAfter());
        assertEquals(Duration.ofSeconds(120), parsed.expiryGrace());
        assertEquals(Duration.ofHours(1), parsed.unknownReviewAfter());
        assertEquals(50, parsed.batchSize());
    }

    @Test
    void theOrphanWindowMustExceedRenewHoldPlusThePeyTimeoutPlusAMargin() {
        // Pey total 5 s + renewHold 10 s + margen 30 s = 45 s: 45 s exactos no bastan, 46 s si.
        assertThrows(IllegalArgumentException.class, () -> settings("PT45S", 5_000, 3_600, "PT1H"));
        assertTrue(settings("PT46S", 5_000, 3_600, "PT1H").orphanAfter().toSeconds() == 46);
        assertThrows(IllegalArgumentException.class, () -> settings("PT10S", 5_000, 3_600, "PT1H"));
    }

    @Test
    void anUnknownReviewWindowShorterThanTheMaximumQrLifeIsRejectedBecauseTheChargeCouldStillBePaid() {
        assertThrows(IllegalArgumentException.class, () -> settings("PT3M", 5_000, 3_600, "PT59M"));
        assertEquals(Duration.ofSeconds(3_600), settings("PT3M", 5_000, 3_600, "PT3600S").unknownReviewAfter());
    }

    @Test
    void aMalformedDurationIsAConfigurationError() {
        assertThrows(IllegalArgumentException.class, () -> settings("tres minutos", 5_000, 3_600, "PT1H"));
    }
}
