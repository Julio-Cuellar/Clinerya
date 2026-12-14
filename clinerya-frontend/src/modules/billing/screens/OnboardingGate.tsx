import { useCallback, useEffect, useState, type ReactNode } from "react";
import { ClinicSetupScreen } from "@modules/clinics/screens/ClinicSetupScreen";
import { clearPendingClinicSetup, isClinicSetupPending } from "@modules/clinics/lib/pendingClinicSetup";
import type { UserProfile } from "@modules/auth/types";
import { planApi } from "@shared/api/api";
import { billingReturnState } from "../billingReturn";
import { clearPendingPlan, pendingPlanFor } from "../pendingPlan";
import { readOnlyNotice, resolveOnboardingStage } from "../onboarding";
import type { ClinicPlan } from "../types";
import { PaymentReturnScreen } from "./PaymentReturnScreen";
import { PlanAdminSelector } from "./PlanSettingsPanel";
import { PlanChoiceScreen } from "./PlanChoiceScreen";

const POLL_MS = 2500;
const MAX_POLLS = 24;

/**
 * Puerta de entrada de la sesión: planes → pago → datos de la clínica → aplicación. Todo se decide
 * con el estado del servidor, así que ir a Stripe y volver no pide iniciar sesión ni se salta pasos.
 */
export function OnboardingGate({
  user,
  setUser,
  children
}: {
  user: UserProfile;
  setUser: (user: UserProfile) => void;
  children: ReactNode;
}) {
  const clinic = user.clinics[0];
  const isOwner = clinic?.role === "CLINIC_ADMIN";
  const [plan, setPlan] = useState<ClinicPlan | null>(null);
  const [loaded, setLoaded] = useState(false);
  const [returnState, setReturnState] = useState(() => billingReturnState(window.location.search));
  const [paymentAcknowledged, setPaymentAcknowledged] = useState(false);
  const [setupPending, setSetupPending] = useState(() => isClinicSetupPending(user.id));
  const [canAssign, setCanAssign] = useState(false);
  const [polls, setPolls] = useState(0);
  const [reactivating, setReactivating] = useState(false);

  const clinicId = clinic?.id;

  const loadPlan = useCallback(() => {
    if (!clinicId) return Promise.resolve();
    return planApi
      .clinicPlan(clinicId)
      .then(setPlan)
      .catch(() => setPlan(null))
      .finally(() => setLoaded(true));
  }, [clinicId]);

  useEffect(() => {
    void loadPlan();
  }, [loadPlan]);

  useEffect(() => {
    if (!clinicId || !isOwner || user.platformAdmin !== true) {
      setCanAssign(false);
      return;
    }
    let cancelled = false;
    planApi.manualAssignmentAvailable(clinicId)
      .then(() => { if (!cancelled) setCanAssign(true); })
      .catch(() => { if (!cancelled) setCanAssign(false); });
    return () => { cancelled = true; };
  }, [clinicId, isOwner, user.platformAdmin]);

  const stage = !clinicId || !loaded
    ? "app"
    : resolveOnboardingStage({
        isOwner,
        hasPlan: plan?.hasPlan ?? false,
        planStatus: plan?.status ?? null,
        returnState,
        setupPending,
        paymentAcknowledged
      });

  // Solo el webhook activa el plan: tras volver de Stripe se consulta hasta que llegue invoice.paid.
  useEffect(() => {
    if (stage !== "confirming" || polls >= MAX_POLLS) return;
    const timer = window.setTimeout(() => {
      setPolls((count) => count + 1);
      void loadPlan();
    }, POLL_MS);
    return () => window.clearTimeout(timer);
  }, [stage, polls, loadPlan]);

  const leavePaymentScreen = () => {
    // Se limpia la URL para que recargar no vuelva a mostrar la confirmación.
    window.history.replaceState({}, "", window.location.pathname);
    setReturnState(null);
    setPaymentAcknowledged(true);
  };

  if (clinicId && !loaded) {
    return <main className="payment-return" aria-busy="true"><div className="payment-spinner" aria-hidden="true" /></main>;
  }

  if (stage === "choose-plan" && clinicId) {
    return (
      <PlanChoiceScreen
        clinicId={clinicId}
        returnState={returnState}
        autoPlan={pendingPlanFor(user.id) ?? undefined}
        onAutoStart={() => clearPendingPlan(user.id)}
        testTools={canAssign ? <PlanAdminSelector clinicId={clinicId} current={plan} onChanged={() => window.location.reload()} /> : undefined}
      />
    );
  }

  if ((stage === "confirming" || stage === "payment-success") && clinicId) {
    return (
      <PaymentReturnScreen
        clinicId={clinicId}
        plan={plan}
        confirmed={stage === "payment-success"}
        onContinue={leavePaymentScreen}
      />
    );
  }

  if (stage === "clinic-setup") {
    return (
      <ClinicSetupScreen
        user={user}
        onDone={(updatedUser) => {
          clearPendingClinicSetup(user.id);
          setSetupPending(false);
          setUser(updatedUser);
        }}
      />
    );
  }

  // Plan vencido: la clinica sigue abierta en solo lectura; el titular puede volver a elegir plan.
  if (reactivating && clinicId) {
    return <PlanChoiceScreen clinicId={clinicId} returnState={returnState} onBack={() => setReactivating(false)} />;
  }

  const notice = readOnlyNotice({ isOwner, hasPlan: plan?.hasPlan ?? false, planStatus: plan?.status ?? null });
  return (
    <>
      {notice && (
        <div className="read-only-banner" role="status">
          <span>{notice.message}</span>
          {notice.canReactivate && (
            <button className="btn primary" type="button" onClick={() => setReactivating(true)}>
              Reactivar suscripción
            </button>
          )}
        </div>
      )}
      {children}
    </>
  );
}
