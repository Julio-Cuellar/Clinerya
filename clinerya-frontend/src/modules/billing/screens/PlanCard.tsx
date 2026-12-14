import { formatStorage } from "../planQuota";
import type { PlanCatalogItem } from "../types";

export const priceFormat = new Intl.NumberFormat("es-MX", { style: "currency", currency: "MXN", maximumFractionDigits: 0 });

/** Acción de una tarjeta: un botón (`onClick`) o un enlace (`href`). */
export interface PlanCardAction {
  label: string;
  onClick?: () => void;
  href?: string;
  busy?: boolean;
}

/**
 * Tarjeta de un plan del catálogo. La comparten Configuración, la elección de plan del registro y la
 * página pública de precios. El plan actual se marca y no ofrece acción; los módulos van plegados.
 */
export function PlanCard({
  plan,
  current = false,
  action,
  headingLevel = 3
}: {
  plan: PlanCatalogItem;
  current?: boolean;
  action?: PlanCardAction;
  headingLevel?: 2 | 3;
}) {
  const Heading = headingLevel === 2 ? "h2" : "h3";
  return (
    <article className={`plan-card${current ? " is-current" : ""}`}>
      <header className="plan-card-head">
        <Heading>{plan.name}</Heading>
        {current && <span className="plan-badge" data-tone="accent">Tu plan</span>}
      </header>
      <p className="plan-card-price">
        <strong>{priceFormat.format(plan.monthlyPriceMxn)}</strong> <span>/ mes</span>
      </p>
      <ul className="plan-card-features">
        <li>{plan.includedUsers === null ? "Usuarios ilimitados" : `${plan.includedUsers} usuarios incluidos`}</li>
        <li>{plan.maxRooms === null ? "Consultorios ilimitados" : `${plan.maxRooms} consultorio(s)`}</li>
        <li>{plan.includedStorageBytes === null ? "Almacenamiento ilimitado" : `${formatStorage(plan.includedStorageBytes)} de almacenamiento`}</li>
      </ul>
      {plan.modules.length > 0 && (
        <details className="plan-card-modules">
          <summary>Ver módulos incluidos ({plan.modules.length})</summary>
          <ul>
            {plan.modules.map((module) => <li key={module}>{module}</li>)}
          </ul>
        </details>
      )}
      {!current && action && (action.href
        ? <a className="btn primary plan-card-action" href={action.href}>{action.label}</a>
        : (
          <button className="btn primary plan-card-action" type="button" disabled={action.busy} onClick={action.onClick}>
            {action.label}
          </button>
        ))}
    </article>
  );
}
