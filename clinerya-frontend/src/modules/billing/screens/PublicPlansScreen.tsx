import { useEffect, useState } from "react";
import { getFriendlyError, planApi } from "@shared/api/api";
import { formatStorage } from "../planQuota";
import type { PlanCatalog } from "../types";

const priceFormat = new Intl.NumberFormat("es-MX", { style: "currency", currency: "MXN", maximumFractionDigits: 0 });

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
          <div className="public-plans-grid">
            {catalog.plans.map((plan) => (
              <article className="public-plan-card" key={plan.code}>
                <h2>{plan.name}</h2>
                <p className="public-plan-price">{priceFormat.format(plan.monthlyPriceMxn)} / mes</p>
                <ul>
                  <li>{plan.includedUsers === null ? "Usuarios ilimitados" : `${plan.includedUsers} usuarios incluidos`}</li>
                  <li>{plan.maxRooms === null ? "Consultorios ilimitados" : `${plan.maxRooms} consultorio(s)`}</li>
                  <li>{plan.includedStorageBytes === null ? "Almacenamiento ilimitado" : `${formatStorage(plan.includedStorageBytes)} de almacenamiento`}</li>
                  {plan.modules.map((module) => <li key={module}>{module}</li>)}
                </ul>
                <a className="btn primary" href={`/?register=true&plan=${plan.code}`}>Elegir {plan.name}</a>
              </article>
            ))}
          </div>
          <p className="description">
            Usuario extra: {priceFormat.format(catalog.extraUserMonthlyMxn)} / mes. Almacenamiento adicional:{" "}
            {catalog.storagePackages.map((pack) => `${pack.gib} GB ${priceFormat.format(pack.monthlyMxn)}`).join(" · ")}.
          </p>
        </>
      )}
    </main>
  );
}
