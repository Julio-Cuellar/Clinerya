package com.jclinical.payments.infra.config;

import com.jclinical.payments.domain.digital.DigitalPaymentsReadPort;
import com.jclinical.payments.domain.pey.PeyCallEvidencePort;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcDigitalPaymentsReader;
import com.jclinical.payments.infra.adapters.out.persistence.JdbcPeyCallEvidence;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.mock;

class DigitalPaymentsPersistenceConfigTest {
    @Test void exposesTheTwoDigitalPaymentsReadAndEvidencePorts() {
        var config = new DigitalPaymentsPersistenceConfig();
        PeyCallEvidencePort evidence = config.peyCallEvidencePort(mock(DataSource.class));
        DigitalPaymentsReadPort reader = config.digitalPaymentsReadPort(mock(JdbcTemplate.class));
        assertInstanceOf(JdbcPeyCallEvidence.class, evidence);
        assertInstanceOf(JdbcDigitalPaymentsReader.class, reader);
    }
}
