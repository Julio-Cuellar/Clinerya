package com.jclinical.agenda.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * I11: una unica conversion Instant a hora civil, con el mismo ZoneId que el Clock de la agenda. La
 * zona sale del reloj, nunca de la JVM en el momento de convertir.
 */
class HoldTimeTest {

    private static final ZoneId MEXICO = ZoneId.of("America/Mexico_City");
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    @Test
    void usesTheZoneOfTheAgendaClock() {
        HoldTime time = HoldTime.of(Clock.fixed(Instant.parse("2026-09-28T14:00:00Z"), MEXICO));

        assertEquals(MEXICO, time.zone());
        assertEquals(LocalDateTime.of(2026, 9, 28, 8, 0), time.toCivil(Instant.parse("2026-09-28T14:00:00Z")));
        assertEquals(Instant.parse("2026-09-28T14:00:00Z"), time.toInstant(LocalDateTime.of(2026, 9, 28, 8, 0)));
    }

    @Test
    void theResultDoesNotDependOnTheJvmDefaultZone() {
        ZoneId original = ZoneId.systemDefault();
        HoldTime time = new HoldTime(MEXICO);
        LocalDateTime civil = LocalDateTime.of(2026, 3, 1, 12, 30);
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Tokyo"));
            Instant underTokyo = time.toInstant(civil);
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Honolulu"));
            Instant underHonolulu = time.toInstant(civil);

            assertEquals(underTokyo, underHonolulu);
            assertEquals(civil, time.toCivil(underTokyo));
        } finally {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(original));
        }
    }

    @Test
    void roundTripsOutsideDaylightSavingAmbiguity() {
        HoldTime time = new HoldTime(NEW_YORK);
        Instant instant = Instant.parse("2026-07-04T16:15:00Z");

        assertEquals(instant, time.toInstant(time.toCivil(instant)));
    }

    @Test
    void anAmbiguousCivilTimeAtFallBackIsTheFirstOccurrence() {
        // 2026-11-01 01:30 ocurre dos veces en Nueva York (EDT y luego EST); se toma la primera.
        HoldTime time = new HoldTime(NEW_YORK);

        assertEquals(Instant.parse("2026-11-01T05:30:00Z"), time.toInstant(LocalDateTime.of(2026, 11, 1, 1, 30)));
    }

    @Test
    void aCivilTimeInTheSpringForwardGapMovesForwardByTheGap() {
        // 2026-03-08 02:30 no existe en Nueva York: se interpreta como 03:30 EDT.
        HoldTime time = new HoldTime(NEW_YORK);

        assertEquals(Instant.parse("2026-03-08T07:30:00Z"), time.toInstant(LocalDateTime.of(2026, 3, 8, 2, 30)));
    }

    @Test
    void rejectsMissingInputs() {
        HoldTime time = new HoldTime(ZoneOffset.UTC);

        assertThrows(NullPointerException.class, () -> time.toInstant(null));
        assertThrows(NullPointerException.class, () -> time.toCivil(null));
        assertThrows(NullPointerException.class, () -> new HoldTime(null));
        assertNotNull(HoldTime.of(Clock.systemUTC()));
    }
}
