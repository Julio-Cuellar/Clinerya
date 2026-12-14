// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { planApi } from "@shared/api/api";
import type { ClinicPlan, PlanUsage } from "../types";
import { PlanSettingsPanel } from "./PlanSettingsPanel";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    planApi: {
      ...actual.planApi,
      clinicPlan: vi.fn(),
      clinicUsage: vi.fn(),
      publicCatalog: vi.fn(),
      trialAvailability: vi.fn(),
      manualAssignmentAvailable: vi.fn(),
      invoices: vi.fn(),
      openBillingPortal: vi.fn(),
      startCheckout: vi.fn()
    }
  };
});

const GB = 1024 * 1024 * 1024;

const catalog = {
  plans: [
    { code: "PLUS", name: "Plus", monthlyPriceMxn: 299, includedUsers: 3, maxRooms: 1, includedStorageBytes: 5 * GB, permissionCount: 5, modules: ["Agenda"] },
    { code: "PRO", name: "Pro", monthlyPriceMxn: 599, includedUsers: 5, maxRooms: 3, includedStorageBytes: 20 * GB, permissionCount: 9, modules: ["Agenda", "Caja"] },
    { code: "MAX", name: "Max", monthlyPriceMxn: 1199, includedUsers: null, maxRooms: null, includedStorageBytes: null, permissionCount: 12, modules: ["Agenda", "Caja", "Nómina"] }
  ],
  extraUserMonthlyMxn: 50,
  storagePackages: [{ gib: 10, monthlyMxn: 99 }]
};

const planOf = (status: string | null, hasPlan = true): ClinicPlan => ({
  hasPlan,
  planCode: hasPlan ? "PRO" : null,
  planName: hasPlan ? "Pro" : null,
  status,
  extraUsers: 0,
  extraStorageBytes: 0,
  userLimit: 5,
  roomLimit: 3,
  storageLimitBytes: 20 * GB
});

const usage = (storageBytes = 4 * GB): PlanUsage => ({
  hasPlan: true,
  collaborators: 4,
  userLimit: 5,
  activeRooms: 2,
  roomLimit: 3,
  storageBytes,
  storageLimitBytes: 20 * GB
});

const assign = vi.fn();

function load(plan: ClinicPlan, usageValue: PlanUsage = usage(), trial = true) {
  vi.mocked(planApi.clinicPlan).mockResolvedValue(plan);
  vi.mocked(planApi.clinicUsage).mockResolvedValue(usageValue);
  vi.mocked(planApi.trialAvailability).mockResolvedValue({ available: trial });
}

describe("PlanSettingsPanel", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(planApi.publicCatalog).mockResolvedValue(structuredClone(catalog) as never);
    vi.mocked(planApi.manualAssignmentAvailable).mockRejectedValue(new Error("403"));
    vi.mocked(planApi.invoices).mockResolvedValue([]);
    vi.mocked(planApi.openBillingPortal).mockResolvedValue({ url: "https://billing.stripe.test/p1" });
    vi.mocked(planApi.startCheckout).mockResolvedValue({ url: "https://checkout.stripe.test/s1" });
    Object.defineProperty(window, "location", { configurable: true, value: { ...window.location, assign, search: "" } });
  });
  afterEach(cleanup);

  it.each([
    { label: "ausente", platformAdmin: undefined },
    { label: "falso", platformAdmin: false }
  ])("no consulta la asignación manual si platformAdmin está $label", async ({ platformAdmin }) => {
    load(planOf("ACTIVE"));
    render(<PlanSettingsPanel clinicId="c1" platformAdmin={platformAdmin} />);
    expect(await screen.findByRole("heading", { name: "Plan Pro" })).toBeTruthy();
    expect(planApi.manualAssignmentAvailable).not.toHaveBeenCalled();
    expect(screen.queryByRole("heading", { name: "Asignar plan (prueba, sin Stripe)" })).toBeNull();
  });

  it("sondea una vez y muestra el selector cuando el admin de plataforma tiene la asignación habilitada", async () => {
    load(planOf("ACTIVE"));
    vi.mocked(planApi.manualAssignmentAvailable).mockResolvedValue(undefined);
    render(<PlanSettingsPanel clinicId="c1" platformAdmin />);
    expect(await screen.findByRole("heading", { name: "Asignar plan (prueba, sin Stripe)" })).toBeTruthy();
    expect(planApi.manualAssignmentAvailable).toHaveBeenCalledTimes(1);
    expect(planApi.manualAssignmentAvailable).toHaveBeenCalledWith("c1");
    expect(screen.getByLabelText("Plan a asignar")).toBeTruthy();
  });

  it("no muestra el selector si el sondeo de asignación manual falla", async () => {
    load(planOf("ACTIVE"));
    vi.mocked(planApi.manualAssignmentAvailable).mockRejectedValue(new Error("403"));
    render(<PlanSettingsPanel clinicId="c1" platformAdmin />);
    expect(await screen.findByRole("heading", { name: "Plan Pro" })).toBeTruthy();
    await waitFor(() => expect(planApi.manualAssignmentAvailable).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole("heading", { name: "Asignar plan (prueba, sin Stripe)" })).toBeNull();
  });

  it("summarises the live plan with its status and price", async () => {
    load(planOf("ACTIVE"));
    render(<PlanSettingsPanel clinicId="c1" />);
    expect(await screen.findByRole("heading", { name: "Plan Pro" })).toBeTruthy();
    expect(screen.getByText("Activo")).toBeTruthy();
    expect(await screen.findByText(/\$599 al mes/)).toBeTruthy();
  });

  it("only offers the billing portal while the subscription is live", async () => {
    load(planOf("ACTIVE"));
    render(<PlanSettingsPanel clinicId="c1" />);
    expect(await screen.findByRole("button", { name: "Administrar suscripción" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: /Pagar con Stripe/ })).toBeNull();
    expect(screen.queryByRole("button", { name: /Suscribirme/ })).toBeNull();
    expect(screen.queryByRole("button", { name: /Empezar prueba/ })).toBeNull();
    expect(screen.queryByLabelText("Plan a contratar")).toBeNull();
  });

  it("opens the Stripe portal from the main action", async () => {
    load(planOf("ACTIVE"));
    render(<PlanSettingsPanel clinicId="c1" />);
    await userEvent.click(await screen.findByRole("button", { name: "Administrar suscripción" }));
    await waitFor(() => expect(assign).toHaveBeenCalledWith("https://billing.stripe.test/p1"));
    expect(planApi.openBillingPortal).toHaveBeenCalledWith("c1");
  });

  it("shows how much of each limit is used", async () => {
    load(planOf("ACTIVE"));
    render(<PlanSettingsPanel clinicId="c1" />);
    const users = await screen.findByRole("progressbar", { name: "Uso de Usuarios" });
    expect(users.getAttribute("value")).toBe("80");
    expect(screen.getByRole("progressbar", { name: "Uso de Consultorios" }).getAttribute("value")).toBe("67");
    expect(screen.getByRole("progressbar", { name: "Uso de Almacenamiento" }).getAttribute("value")).toBe("20");
    expect(screen.getByText("de 20 GB")).toBeTruthy();
  });

  it("warns when a limit is close", async () => {
    load(planOf("ACTIVE"), usage(17 * GB));
    render(<PlanSettingsPanel clinicId="c1" />);
    expect(await screen.findByText(/Almacenamiento: estás cerca del límite de tu plan \(85%\)/)).toBeTruthy();
  });

  it("compares the plans and highlights the current one without extra storage", async () => {
    load(planOf("ACTIVE"));
    render(<PlanSettingsPanel clinicId="c1" />);
    expect(await screen.findByText("Compara los planes")).toBeTruthy();
    expect(await screen.findByRole("heading", { name: "Plus" })).toBeTruthy();
    expect(screen.getAllByText("Tu plan")).toHaveLength(1);
    expect(screen.queryByLabelText("Almacenamiento extra")).toBeNull();
  });

  it("lists the invoice history", async () => {
    load(planOf("ACTIVE"));
    render(<PlanSettingsPanel clinicId="c1" />);
    expect(await screen.findByText("Historial de facturación")).toBeTruthy();
    expect(await screen.findByText("Todavía no hay facturas.")).toBeTruthy();
  });

  it("flags a pending payment and keeps the portal as the way to fix it", async () => {
    load(planOf("GRACE"));
    render(<PlanSettingsPanel clinicId="c1" />);
    expect(await screen.findByText("Pago pendiente")).toBeTruthy();
    expect(screen.getByText(/No pudimos cobrar tu suscripción/)).toBeTruthy();
    expect(screen.getByRole("button", { name: "Administrar suscripción" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: /Suscribirme/ })).toBeNull();
  });

  it("lets an expired plan subscribe again with a checkout and no extra storage", async () => {
    load(planOf("LAPSED"), usage(), false);
    render(<PlanSettingsPanel clinicId="c1" />);
    expect(await screen.findByText("Vencido")).toBeTruthy();
    expect(screen.getByText(/Tu plan venció/)).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Administrar suscripción" })).toBeNull();
    await userEvent.click(await screen.findByRole("button", { name: "Suscribirme a Pro" }));
    await waitFor(() => expect(assign).toHaveBeenCalledWith("https://checkout.stripe.test/s1"));
    expect(vi.mocked(planApi.startCheckout).mock.calls[0][0]).toBe("c1");
    expect(vi.mocked(planApi.startCheckout).mock.calls[0][1]).toEqual({ planCode: "PRO", extraUsers: 0, storageGib: 0 });
  });

  it("invites a clinic without a plan to start the trial only when it is still available", async () => {
    load(planOf(null, false), usage(), true);
    render(<PlanSettingsPanel clinicId="c1" />);
    expect(await screen.findByText(/Elige un plan para comenzar tu prueba de 14 días/)).toBeTruthy();
    expect(await screen.findByRole("button", { name: "Empezar prueba de 14 días con Plus" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Administrar suscripción" })).toBeNull();
  });

  it("does not promise a trial that was already used", async () => {
    load(planOf(null, false), usage(), false);
    render(<PlanSettingsPanel clinicId="c1" />);
    expect(await screen.findByRole("button", { name: "Suscribirme a Plus" })).toBeTruthy();
    expect(screen.queryByText(/14 días/)).toBeNull();
  });

  it("shows a loading state while the plan is fetched", () => {
    vi.mocked(planApi.clinicPlan).mockReturnValue(new Promise(() => undefined));
    vi.mocked(planApi.clinicUsage).mockReturnValue(new Promise(() => undefined));
    vi.mocked(planApi.trialAvailability).mockReturnValue(new Promise(() => undefined));
    render(<PlanSettingsPanel clinicId="c1" />);
    expect(screen.getByRole("status", { name: "Cargando plan" })).toBeTruthy();
  });

  it("shows the error when the plan cannot be loaded", async () => {
    vi.mocked(planApi.clinicPlan).mockRejectedValue(new Error("boom"));
    vi.mocked(planApi.clinicUsage).mockRejectedValue(new Error("boom"));
    vi.mocked(planApi.trialAvailability).mockResolvedValue({ available: false });
    render(<PlanSettingsPanel clinicId="c1" />);
    expect(await screen.findByRole("alert")).toBeTruthy();
  });
});
