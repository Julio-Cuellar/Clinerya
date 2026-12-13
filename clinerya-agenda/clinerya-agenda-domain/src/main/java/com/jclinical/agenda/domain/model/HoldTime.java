package com.jclinical.agenda.domain.model;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;

/**
 * Unica funcion de conversion {@code Instant} a hora civil de la agenda (invariante I11 del plan de pagos).
 * Los apartados ({@code start_at}, {@code end_at}, {@code expires_at}) son hora civil de la clinica
 * ({@code timestamp} sin zona) y los pagos viven en UTC; toda comparacion de vigencia entre modulos pasa
 * por aqui, con el mismo {@link ZoneId} que el {@link Clock} de la agenda. Nunca se usa la zona por omision
 * de la JVM en el momento de convertir: la zona sale del reloj con que se construyo.
 * <p>
 * Casos limite del horario de verano: una hora civil ambigua (retroceso) se toma como su primera ocurrencia
 * (offset previo a la transicion) y una hora inexistente (adelanto) se desplaza por la duracion del hueco,
 * que es el comportamiento de {@link ZonedDateTime#of(LocalDateTime, ZoneId)}.
 */
public final class HoldTime {

    private final ZoneId zone;

    public HoldTime(ZoneId zone) {
        this.zone = Objects.requireNonNull(zone, "zone");
    }

    /** Conversion con la zona del reloj de la agenda. */
    public static HoldTime of(Clock clock) {
        return new HoldTime(Objects.requireNonNull(clock, "clock").getZone());
    }

    public ZoneId zone() {
        return zone;
    }

    /** Hora civil de la clinica que corresponde al instante UTC. */
    public LocalDateTime toCivil(Instant instant) {
        return LocalDateTime.ofInstant(Objects.requireNonNull(instant, "instant"), zone);
    }

    /** Instante UTC de una hora civil de la clinica (ver casos limite del horario de verano en la clase). */
    public Instant toInstant(LocalDateTime civil) {
        return ZonedDateTime.of(Objects.requireNonNull(civil, "civil"), zone).toInstant();
    }
}
