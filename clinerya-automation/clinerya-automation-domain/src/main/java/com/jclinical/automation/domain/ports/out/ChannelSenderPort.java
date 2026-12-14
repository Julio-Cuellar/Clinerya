package com.jclinical.automation.domain.ports.out;

import com.jclinical.automation.domain.model.OutboundReply;
import java.util.UUID;

/** Emisor de mensajes directos de un canal; plantillas y ventanas quedan en la política del despachador. */
public interface ChannelSenderPort {
    String channel();
    WhatsAppSenderPort.SendResult send(UUID clinicId, String phone, OutboundReply reply);
}
