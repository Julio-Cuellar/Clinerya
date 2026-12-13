package com.jclinical.automation.domain.telegram;

import com.jclinical.automation.domain.ports.out.ChannelSenderPort;

/** Envío Telegram por clinicId y teléfono enlazado, sin política de ventana de WhatsApp. */
public interface TelegramOutboundPort extends ChannelSenderPort {}
