package com.jclinical.payments.infra.config;

import com.jclinical.core.security.crypto.FieldCipher;
import com.jclinical.payments.domain.account.ClinicPeyCredentialsPort;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcClinicPeyCredentialsRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Path;

/** Configura el almacén de credenciales de Pey también cuando la emisión CoDi está desactivada. */
@Configuration(proxyBeanMethods = false)
public class PeyCredentialsConfig {

    /** Usa la misma clave maestra y el mismo almacén de claves que Automation. */
    @Bean
    public FieldCipher paymentsFieldCipher(
            @Value("${medicloud.security.encryption-key}") String encryptionKey,
            @Value("${medicloud.security.key-store-dir:/app/secrets}") String keyStoreDir) {
        return FieldCipher.fromConfiguration(
                encryptionKey, keyStoreDir == null || keyStoreDir.isBlank() ? null : Path.of(keyStoreDir));
    }

    /** Expone la persistencia cifrada por clínica. */
    @Bean
    public ClinicPeyCredentialsPort clinicPeyCredentialsRepository(JdbcTemplate jdbc, FieldCipher paymentsFieldCipher) {
        return new JdbcClinicPeyCredentialsRepository(jdbc, paymentsFieldCipher);
    }
}
