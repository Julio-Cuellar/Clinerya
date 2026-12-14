import { useEffect, useState } from "react";
import { planApi } from "@shared/api/api";
import type { TrialAvailability } from "./trialCopy";

/**
 * Consulta si la clínica todavía puede usar la prueba de 14 días (solo la primera suscripción).
 * `null` mientras responde el servidor; ante cualquier error se asume `false` para no prometer una
 * prueba que Stripe podría no aplicar.
 */
export function useTrialAvailable(clinicId: string | null | undefined): TrialAvailability {
  const [available, setAvailable] = useState<TrialAvailability>(null);

  useEffect(() => {
    if (!clinicId) return;
    let cancelled = false;
    planApi
      .trialAvailability(clinicId)
      .then((result) => !cancelled && setAvailable(result.available))
      .catch(() => !cancelled && setAvailable(false));
    return () => {
      cancelled = true;
    };
  }, [clinicId]);

  return available;
}
