package com.jclinical.app.security;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class ClinicAccessWebConfig implements WebMvcConfigurer {

    private final ClinicAccessInterceptor clinicAccessInterceptor;
    private final LapsedPlanReadOnlyInterceptor lapsedPlanReadOnlyInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(clinicAccessInterceptor)
                .addPathPatterns("/api/v1/clinics/**")
                .excludePathPatterns("/api/v1/clinics/*/history-templates/**");
        // Despues de comprobar la pertenencia. Facturacion queda fuera: con el plan vencido el
        // titular necesita poder pagar o abrir el portal para reactivar.
        registry.addInterceptor(lapsedPlanReadOnlyInterceptor)
                .addPathPatterns("/api/v1/clinics/**", "/api/v1/patients/**", "/api/clinics/*/waiting-list/**")
                .excludePathPatterns("/api/v1/clinics/*/billing/**");
    }
}
