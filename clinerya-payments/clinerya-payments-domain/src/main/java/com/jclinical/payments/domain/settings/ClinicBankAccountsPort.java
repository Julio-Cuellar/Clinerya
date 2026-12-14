package com.jclinical.payments.domain.settings;

import com.jclinical.core.payments.CodiBankAccountsPort;

/** Puerto de salida de la configuración de Pey hacia el catálogo CoDi de la clínica. */
@FunctionalInterface
public interface ClinicBankAccountsPort extends CodiBankAccountsPort {}
