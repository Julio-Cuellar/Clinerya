package com.jclinical.automation.domain.ports.out;

import java.util.UUID;

/**
 * Estado del canal de Telegram de una clinica para decidir si se puede activar el asistente. Lo implementa el frente de
 * Telegram; los ajustes del asistente lo consultan sin conocer sus tablas.
 */
public interface TelegramReadinessPort {

    /** {@code true} si el bot esta configurado, con webhook registrado y la conexion probada. */
    boolean isVerified(UUID clinicId);
}
