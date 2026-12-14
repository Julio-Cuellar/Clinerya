package com.jclinical.billing.infra.adapters.in.web;

import com.jclinical.billing.infra.adapters.in.web.dto.PlanCatalogResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Catálogo de planes: autenticado para la app y público (solo precios, topes y resumen) para la página de precios. */
@RestController
@RequestMapping("/api/v1")
public class PlanController {

    /** Catálogo comercial para usuarios con sesión. */
    @GetMapping("/plans/catalog")
    public ResponseEntity<PlanCatalogResponse> catalog() {
        return ResponseEntity.ok(PlanCatalogFactory.build());
    }

    /** Mismo catálogo sin sesión, para la página de precios y la elección de plan tras el registro. */
    @GetMapping("/public/plans")
    public ResponseEntity<PlanCatalogResponse> publicPlans() {
        return ResponseEntity.ok(PlanCatalogFactory.build());
    }
}
