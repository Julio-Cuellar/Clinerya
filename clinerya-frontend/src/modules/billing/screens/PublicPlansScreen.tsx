import { useEffect, useState } from "react";
import { getFriendlyError, planApi } from "@shared/api/api";
import { PlanCard, priceFormat } from "./PlanCard";
import type { PlanCatalog } from "../types";

/** Pagina publica de precios: solo informa y lleva al registro con el plan elegido. */
export function PublicPlansScreen() {
  const [catalog, setCatalog] = useState<PlanCatalog | null>(null);
  const [error, setError] = useState("");

  useEffect(() => {
    planApi
      .publicCatalog()
      .then(setCatalog)
      .catch((caught) => setError(getFriendlyError(caught)));
  }, []);

  return (
    <main className="public-plans">
      <h1>Planes de Clinerya</h1>
      <p className="description">Precios en MXN por mes, sin IVA.</p>
      {error && <p className="form-error" role="alert">{error}</p>}
      {!catalog && !error && <p className="description">Cargando planes...</p>}
      {catalog && (
        <>
          <div className="plan-card-grid">
            {catalog.plans.map((plan) => (
              <PlanCard
                key={plan.code}
                plan={plan}
                headingLevel={2}
                action={{ label: `Elegir ${plan.name}`, href: `/?register=true&plan=${plan.code}` }}
              />
            ))}
          </div>
          <p className="description">Usuario extra: {priceFormat.format(catalog.extraUserMonthlyMxn)} / mes.</p>
        </>
      )}
    </main>
  );
}
