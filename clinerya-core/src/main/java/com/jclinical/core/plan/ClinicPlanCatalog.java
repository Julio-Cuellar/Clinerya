package com.jclinical.core.plan;

import static com.jclinical.core.security.StaffPermission.*;

import com.jclinical.core.security.StaffPermission;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Catálogo de planes definido en código: qué permisos y límites trae cada plan.
 * Los planes son acumulativos (Pro incluye Plus, Max incluye Pro).
 */
public final class ClinicPlanCatalog {

    private static final long GIB = 1024L * 1024L * 1024L;

    private static final Set<StaffPermission> PLUS_PERMISSIONS = EnumSet.of(
            // Panel
            VIEW_DASHBOARD, VIEW_DASHBOARD_METRICS, VIEW_OPERATIONAL_ALERTS, VIEW_NOTIFICATIONS,
            // Agenda
            MANAGE_AGENDA, VIEW_AGENDA, CREATE_APPOINTMENTS, EDIT_APPOINTMENTS, CANCEL_APPOINTMENTS,
            MANAGE_WAITING_LIST, MANAGE_SCHEDULES,
            // Consultorios
            MANAGE_ROOMS, VIEW_ROOMS, CREATE_ROOMS, EDIT_ROOMS,
            // Atención al paciente
            VIEW_PATIENT_CARE, MANAGE_PATIENT_CARE, CREATE_VISITS, EDIT_VISITS, MANAGE_PRESCRIPTIONS,
            // Pacientes
            MANAGE_PATIENTS, VIEW_PATIENTS, CREATE_PATIENTS, EDIT_PATIENTS, EXPORT_PATIENTS,
            // Expediente clínico
            VIEW_MEDICAL_RECORDS, EDIT_MEDICAL_RECORDS, CREATE_CLINICAL_NOTES, EDIT_CLINICAL_NOTES,
            VIEW_RECORD_DOCUMENTS, MANAGE_RECORD_TEMPLATES,
            // Tratamientos
            MANAGE_TREATMENTS, VIEW_TREATMENTS, MANAGE_TREATMENT_CATALOG, MANAGE_QUOTATIONS,
            MANAGE_PROCEDURES, REGISTER_TREATMENT_SALES,
            // Caja
            MANAGE_CASH, VIEW_CASH, CREATE_CHARGES, MANAGE_REFUNDS, MANAGE_CASH_CUTS, MANAGE_EXPENSES,
            // Contabilidad: registro de movimientos y estado de resultados
            VIEW_ACCOUNTING, VIEW_JOURNAL_ENTRIES, CREATE_JOURNAL_ENTRIES, VIEW_FINANCIAL_REPORTS,
            // Personal y clínica
            MANAGE_STAFF, VIEW_STAFF, MANAGE_CLINIC, VIEW_CLINIC_SETTINGS,
            // Chatbot (incluido en todos los planes)
            MANAGE_CHATBOT);

    private static final Set<StaffPermission> PRO_ONLY = EnumSet.of(
            ASSIGN_ROOM_STAFF,
            MANAGE_INVENTORY, VIEW_INVENTORY, MANAGE_MATERIALS, MANAGE_INVENTORY_MOVEMENTS,
            MANAGE_ACCOUNTING, MANAGE_BANK_ACCOUNTS,
            MANAGE_STAFF_PERMISSIONS, MANAGE_ATTENDANCE, MANAGE_STAFF_ACTIVITY,
            MANAGE_INTEGRATIONS,
            MANAGE_CODI_PAYMENTS);

    private static final Set<StaffPermission> MAX_ONLY = EnumSet.of(
            MANAGE_PURCHASES, MANAGE_INVENTORY_LOTS,
            VIEW_ADVANCED_REPORTS,
            MANAGE_PAYROLL, VIEW_PAYROLL,
            MANAGE_CLINIC_BACKUPS);

    private static final Map<ClinicPlanCode, ClinicPlanDefinition> PLANS = buildPlans();

    private ClinicPlanCatalog() {
    }

    private static Map<ClinicPlanCode, ClinicPlanDefinition> buildPlans() {
        Set<StaffPermission> plus = EnumSet.copyOf(PLUS_PERMISSIONS);
        Set<StaffPermission> pro = EnumSet.copyOf(plus);
        pro.addAll(PRO_ONLY);
        Set<StaffPermission> max = EnumSet.copyOf(pro);
        max.addAll(MAX_ONLY);

        Map<ClinicPlanCode, ClinicPlanDefinition> plans = new EnumMap<>(ClinicPlanCode.class);
        plans.put(ClinicPlanCode.PLUS, new ClinicPlanDefinition(
                ClinicPlanCode.PLUS, "Plus", new PlanLimits(2, 1, 10 * GIB), plus));
        plans.put(ClinicPlanCode.PRO, new ClinicPlanDefinition(
                ClinicPlanCode.PRO, "Pro", new PlanLimits(5, 3, 20 * GIB), pro));
        plans.put(ClinicPlanCode.MAX, new ClinicPlanDefinition(
                ClinicPlanCode.MAX, "Max", new PlanLimits(10, null, 500 * GIB), max));
        return plans;
    }

    /** Definición (límites y permisos) del plan indicado. */
    public static ClinicPlanDefinition get(ClinicPlanCode code) {
        return PLANS.get(code);
    }

    /** Planes de menor a mayor. */
    public static List<ClinicPlanDefinition> all() {
        return new ArrayList<>(PLANS.values());
    }

    /** Plan más bajo que incluye el permiso. */
    public static ClinicPlanCode minimumPlanFor(StaffPermission permission) {
        for (ClinicPlanDefinition plan : PLANS.values()) {
            if (plan.includes(permission)) {
                return plan.code();
            }
        }
        throw new IllegalStateException("Permiso sin plan asignado: " + permission);
    }
}
