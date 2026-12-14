package com.jclinical.automation.domain.model;

import java.util.List;

/**
 * Respuesta al paciente: texto y, si aplica, las opciones que puede elegir. Un cobro por QR puede traer además la
 * imagen del QR ({@code imagePng}) con su pie de foto: el canal la envía como imagen y, si no puede, usa
 * {@code text} (que siempre es el respaldo completo). La imagen es dato sensible de cobro: no se loguea.
 */
public record OutboundReply(String text, List<ConversationOption> options, byte[] imagePng, String imageCaption) {

    public OutboundReply {
        options = options == null ? List.of() : List.copyOf(options);
        imagePng = imagePng == null || imagePng.length == 0 ? null : imagePng.clone();
        imageCaption = imagePng == null ? null : imageCaption;
    }

    public OutboundReply(String text, List<ConversationOption> options) {
        this(text, options, null, null);
    }

    public static OutboundReply text(String text) {
        return new OutboundReply(text, List.of());
    }

    /** Imagen con pie de foto; {@code fallbackText} es lo que se envía si la imagen no se puede entregar. */
    public static OutboundReply image(String fallbackText, byte[] png, String caption) {
        return new OutboundReply(fallbackText, List.of(), png, caption);
    }

    public boolean hasImage() {
        return imagePng != null;
    }

    /** Solo el texto de respaldo, sin la imagen. */
    public OutboundReply withoutImage() {
        return new OutboundReply(text, options);
    }

    /** Copia defensiva: el arreglo del registro no se comparte. */
    @Override
    public byte[] imagePng() {
        return imagePng == null ? null : imagePng.clone();
    }

    /** Sin el texto ni la imagen del cobro: este objeto no debe llegar a un log. */
    @Override
    public String toString() {
        return "OutboundReply[redacted]";
    }
}
