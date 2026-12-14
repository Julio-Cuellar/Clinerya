// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { planApi } from "@shared/api/api";
import { PublicPlansScreen } from "./PublicPlansScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, planApi: { ...actual.planApi, publicCatalog: vi.fn() } };
});

const catalog = {
  plans: [
    { code: "PLUS", name: "Plus", monthlyPriceMxn: 299, includedUsers: 3, maxRooms: 1, includedStorageBytes: 1, permissionCount: 5, modules: ["Agenda"] },
    { code: "PRO", name: "Pro", monthlyPriceMxn: 599, includedUsers: 5, maxRooms: 3, includedStorageBytes: 1, permissionCount: 9, modules: ["Agenda", "Caja"] }
  ],
  extraUserMonthlyMxn: 50,
  storagePackages: [{ gib: 10, monthlyMxn: 99 }]
};

describe("PublicPlansScreen", () => {
  beforeEach(() => {
    vi.mocked(planApi.publicCatalog).mockResolvedValue(structuredClone(catalog) as never);
  });
  afterEach(cleanup);

  it("shows a card per plan that leads to the registration with that plan", async () => {
    render(<PublicPlansScreen />);
    expect(await screen.findByRole("heading", { name: "Pro" })).toBeTruthy();
    expect(screen.getByRole("link", { name: "Elegir Plus" }).getAttribute("href")).toBe("/?register=true&plan=PLUS");
    expect(screen.getByRole("link", { name: "Elegir Pro" }).getAttribute("href")).toBe("/?register=true&plan=PRO");
  });

  it("does not advertise extra storage packages that cannot be bought yet", async () => {
    render(<PublicPlansScreen />);
    expect(await screen.findByRole("heading", { name: "Pro" })).toBeTruthy();
    expect(screen.queryByText(/Almacenamiento adicional/)).toBeNull();
    expect(screen.getByText(/Usuario extra: \$50/)).toBeTruthy();
  });

  it("shows the error when the catalog cannot be loaded", async () => {
    vi.mocked(planApi.publicCatalog).mockRejectedValue(new Error("boom"));
    render(<PublicPlansScreen />);
    expect(await screen.findByRole("alert")).toBeTruthy();
  });
});
