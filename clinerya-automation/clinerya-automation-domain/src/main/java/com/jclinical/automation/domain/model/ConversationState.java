package com.jclinical.automation.domain.model;

/**
 * Estados de la conversacion con el paciente (ver documentacion/automatizacion/flujo-citas-whatsapp.md).
 * Solo existen las transiciones que el motor implementa; los estados terminales no aceptan mensajes y
 * el siguiente mensaje del mismo celular abre una conversacion nueva.
 */
public enum ConversationState {
    IDENTIFICANDO,
    ELEGIR_PACIENTE,
    MENU,
    /** Conversacion conducida por el agente: texto libre, listas o botones cuando hay que elegir. */
    CONVERSANDO,
    /** Una persona de la clinica atiende el chat; el agente no contesta. */
    ATENCION_HUMANA,
    ELEGIR_MEDICO,
    ELEGIR_CUPO,
    ESPERANDO_MEDICO,
    /** El medico acepto y el anticipo esta pendiente: no hay cita hasta que se confirme el pago. */
    ESPERANDO_PAGO,
    /** El medico propuso otros horarios; el paciente elige uno o los declina. */
    ELEGIR_OPCION_MEDICO,
    /** Paciente nuevo (CU-4): autoriza o no el contacto antes de dar sus datos. */
    REGISTRO_CONSENTIMIENTO,
    REGISTRO_NOMBRE,
    REGISTRO_APELLIDOS,
    REGISTRO_NACIMIENTO,
    REGISTRO_SEXO,
    REGISTRO_CORREO,
    CERRADA(true),
    EXPIRADA(true);

    private final boolean terminal;

    ConversationState() {
        this(false);
    }

    ConversationState(boolean terminal) {
        this.terminal = terminal;
    }

    public boolean isTerminal() {
        return terminal;
    }
}
