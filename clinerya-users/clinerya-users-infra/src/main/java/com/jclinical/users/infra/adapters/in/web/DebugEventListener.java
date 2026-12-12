package com.jclinical.users.infra.adapters.in.web;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Bus de depuracion: deja constancia de que paso un evento de aplicacion de {@code com.jclinical}.
 *
 * <p>Solo registra el nombre de la clase del evento. Nunca su contenido ({@code toString()}): los eventos pueden
 * llevar datos personales (p. ej. el telefono de WhatsApp del paciente en {@code RealtimePush}) y los registros no
 * pueden contener PII.
 */
@Component
@Slf4j
public class DebugEventListener {

    @EventListener
    public void handleAnyEvent(Object event) {
        if (event.getClass().getPackageName().startsWith("com.jclinical")) {
            log.info("<<<< [BUS DE EVENTOS] Recibido: {}", event.getClass().getSimpleName());
        }
    }
}
