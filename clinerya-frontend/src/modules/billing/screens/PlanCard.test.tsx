// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { PlanCatalogItem } from "../types";
import { PlanCard } from "./PlanCard";

const GB = 1024 * 1024 * 1024;

const pro: PlanCatalogItem = {
  code: "PRO",
  name: "Pro",
  monthlyPriceMxn: 599,
  includedUsers: 5,
  maxRooms: 3,
  includedStorageBytes: 20 * GB,
  permissionCount: 9,
  modules: ["Agenda", "Pacientes"]
};

const max: PlanCatalogItem = { ...pro, code: "MAX", name: "Max", monthlyPriceMxn: 1199, includedUsers: null, maxRooms: null, includedStorageBytes: null };

describe("PlanCard", () => {
  afterEach(cleanup);

  it("shows the name, the monthly price and the limits of the plan", () => {
    render(<PlanCard plan={pro} />);
    expect(screen.getByRole("heading", { name: "Pro" })).toBeTruthy();
    expect(screen.getByText(/\$599/)).toBeTruthy();
    expect(screen.getByText("5 usuarios incluidos")).toBeTruthy();
    expect(screen.getByText("3 consultorio(s)")).toBeTruthy();
    expect(screen.getByText("20 GB de almacenamiento")).toBeTruthy();
  });

  it("says unlimited for the limits a plan does not cap", () => {
    render(<PlanCard plan={max} />);
    expect(screen.getByText("Usuarios ilimitados")).toBeTruthy();
    expect(screen.getByText("Consultorios ilimitados")).toBeTruthy();
    expect(screen.getByText("Almacenamiento ilimitado")).toBeTruthy();
  });

  it("keeps the module list folded behind a summary", () => {
    render(<PlanCard plan={pro} />);
    expect(screen.getByText("Ver módulos incluidos (2)")).toBeTruthy();
    expect(screen.getByText("Agenda")).toBeTruthy();
  });

  it("marks the current plan and offers no action on it", () => {
    render(<PlanCard plan={pro} current action={{ label: "Suscribirme a Pro", onClick: vi.fn() }} />);
    expect(screen.getByText("Tu plan")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Suscribirme a Pro" })).toBeNull();
  });

  it("runs the action when its button is pressed and blocks it while busy", async () => {
    const onClick = vi.fn();
    const { rerender } = render(<PlanCard plan={pro} action={{ label: "Suscribirme a Pro", onClick }} />);
    await userEvent.click(screen.getByRole("button", { name: "Suscribirme a Pro" }));
    expect(onClick).toHaveBeenCalledTimes(1);

    rerender(<PlanCard plan={pro} action={{ label: "Abriendo Stripe...", onClick, busy: true }} />);
    expect((screen.getByRole("button", { name: "Abriendo Stripe..." }) as HTMLButtonElement).disabled).toBe(true);
  });

  it("renders a link when the action carries an href", () => {
    render(<PlanCard plan={pro} action={{ label: "Elegir Pro", href: "/?register=true&plan=PRO" }} />);
    expect(screen.getByRole("link", { name: "Elegir Pro" }).getAttribute("href")).toBe("/?register=true&plan=PRO");
  });
});
