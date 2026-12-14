package com.jclinical.payments.infra.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Activa la API cuando está disponible el lector JDBC del frente A. */
@ConfigurationProperties(prefix = "app.payments.digital")
public class DigitalPaymentsProperties {
    private boolean enabled = true;
    private int resendMaxPerHour = 3;
    private long resendMinimumIntervalMinutes = 2;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public int getResendMaxPerHour() { return resendMaxPerHour; }
    public void setResendMaxPerHour(int resendMaxPerHour) { this.resendMaxPerHour = resendMaxPerHour; }
    public long getResendMinimumIntervalMinutes() { return resendMinimumIntervalMinutes; }
    public void setResendMinimumIntervalMinutes(long resendMinimumIntervalMinutes) { this.resendMinimumIntervalMinutes = resendMinimumIntervalMinutes; }
}
