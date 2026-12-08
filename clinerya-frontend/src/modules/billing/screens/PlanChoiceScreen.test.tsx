// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { planApi } from "@shared/api/api";
import { PlanChoiceScreen } from "./PlanChoiceScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, planApi: { ...actual.planApi, publicCatalog: vi.fn(), startCheckout: vi.fn(), trialAvailability: vi.fn() } };
});

const catalog = {
  plans: [
    { code: "PLUS", name: "Plus", monthlyPriceMxn: 299, includedUsers: 3, maxRooms: 1, includedStorageBytes: 1, permissionCount: 5, modules: [] },
    { code: "PRO", name: "Pro", monthlyPriceMxn: 599, includedUsers: 8, maxRooms: 3, includedStorageBytes: 1, permissionCount: 9, modules: [] }
  ],
  extraUserMonthlyMxn: 50,
  storagePackages: []
} as const;

const assign = vi.fn();

describe("PlanChoiceScreen with a plan chosen in the registration link", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(planApi.publicCatalog).mockResolvedValue(structuredClone(catalog) as never);
    vi.mocked(planApi.startCheckout).mockResolvedValue({ url: "https://checkout.stripe.test/s1" });
    vi.mocked(planApi.trialAvailability).mockResolvedValue({ available: true });
    Object.defineProperty(window, "location", { configurable: true, value: { ...window.location, assign } });
  });
  afterEach(cleanup);

  it("starts the checkout for that plan without asking again", async () => {
    const onAutoStart = vi.fn();
    render(<PlanChoiceScreen clinicId="c1" returnState={null} autoPlan="PRO" onAutoStart={onAutoStart} />);
    await waitFor(() => expect(assign).toHaveBeenCalledWith("https://checkout.stripe.test/s1"));
    expect(planApi.startCheckout).toHaveBeenCalledTimes(1);
    expect(vi.mocked(planApi.startCheckout).mock.calls[0][0]).toBe("c1");
    expect(vi.mocked(planApi.startCheckout).mock.calls[0][1]).toEqual({ planCode: "PRO", extraUsers: 0, storageGib: 0 });
    expect(onAutoStart).toHaveBeenCalledTimes(1);
  });

  it("does not offer extra storage even when the catalog has packages", async () => {
    vi.mocked(planApi.publicCatalog).mockResolvedValue({ ...structuredClone(catalog), storagePackages: [{ gib: 10, monthlyMxn: 99 }] } as never);
    render(<PlanChoiceScreen clinicId="c1" returnState={null} />);
    expect(await screen.findByText("Pro")).toBeTruthy();
    expect(screen.queryByLabelText("Almacenamiento extra")).toBeNull();
    await userEvent.click(screen.getByRole("button", { name: /Pro/ }));
    expect(vi.mocked(planApi.startCheckout).mock.calls[0][1]).toEqual({ planCode: "PRO", extraUsers: 0, storageGib: 0 });
  });

  it("does not start anything when no plan came from the link", async () => {
    render(<PlanChoiceScreen clinicId="c1" returnState={null} />);
    expect(await screen.findByText("Pro")).toBeTruthy();
    expect(planApi.startCheckout).not.toHaveBeenCalled();
  });

  it("does not start again after Stripe sent the customer back cancelled", async () => {
    render(<PlanChoiceScreen clinicId="c1" returnState="cancelled" autoPlan="PRO" />);
    expect(await screen.findByText(/Cancelaste el pago/)).toBeTruthy();
    expect(planApi.startCheckout).not.toHaveBeenCalled();
  });

  it("offers the 14-day trial to a clinic that never had a subscription", async () => {
    render(<PlanChoiceScreen clinicId="c1" returnState={null} />);
    expect(await screen.findByRole("button", { name: "Empezar prueba de 14 días con Pro" })).toBeTruthy();
    expect(planApi.trialAvailability).toHaveBeenCalledWith("c1");
  });

  it("does not promise a trial to a clinic that already had a subscription", async () => {
    vi.mocked(planApi.trialAvailability).mockResolvedValue({ available: false });
    render(<PlanChoiceScreen clinicId="c1" returnState={null} />);
    expect(await screen.findByRole("button", { name: "Suscribirme a Pro" })).toBeTruthy();
    expect(screen.queryByText(/14 días/)).toBeNull();
  });

  it("does not promise a trial when availability cannot be checked", async () => {
    vi.mocked(planApi.trialAvailability).mockRejectedValue(new Error("sin red"));
    render(<PlanChoiceScreen clinicId="c1" returnState={null} />);
    expect(await screen.findByRole("button", { name: "Suscribirme a Pro" })).toBeTruthy();
    expect(screen.queryByText(/14 días/)).toBeNull();
  });

  it("shows the plan choice with the error when the automatic checkout fails", async () => {
    vi.mocked(planApi.startCheckout).mockRejectedValue(new Error("boom"));
    render(<PlanChoiceScreen clinicId="c1" returnState={null} autoPlan="PRO" />);
    expect(await screen.findByRole("alert")).toBeTruthy();
    expect(await screen.findByText("Plus")).toBeTruthy();
    expect(assign).not.toHaveBeenCalled();
  });
});
