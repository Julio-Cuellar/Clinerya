package com.jclinical.payments.infra.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Activa la API cuando está disponible el lector JDBC del frente A. */
@ConfigurationProperties(prefix = "app.payments.digital")
public class DigitalPaymentsProperties {
    private boolean enabled = true;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
