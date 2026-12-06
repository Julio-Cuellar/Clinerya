// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { UserProfile } from "@modules/auth/types";
import { Sidebar } from "./Sidebar";

const user: UserProfile = {
  id: "u1", email: "ana@example.test", fullName: "Ana Díaz", emailVerified: true,
  themePreference: "SYSTEM", active: true, clinics: []
};
const props = (overrides: Partial<React.ComponentProps<typeof Sidebar>> = {}): React.ComponentProps<typeof Sidebar> => ({
  active: "dashboard", setActive: vi.fn(), collapsed: false, setCollapsed: vi.fn(), user, initials: "AD",
  onLogout: vi.fn(), ...overrides
});

describe("Sidebar", () => {
  afterEach(cleanup);

  it("filters navigation by role and permissions and displays the cash badge", async () => {
    const setActive = vi.fn();
    render(<Sidebar {...props({ userRole: "RECEPTIONIST", activeClinic: "Clínica Centro", cajaNotificationCount: 3, setActive })} />);
    expect(screen.getByRole("button", { name: "Clínica Centro" })).toBeTruthy();
    expect(screen.getByRole("button", { name: /Agenda/ })).toBeTruthy();
    expect(screen.queryByRole("button", { name: /Inventario/ })).toBeNull();
    expect(screen.getByText("3")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: /Pacientes/ }));
    expect(setActive).toHaveBeenCalledWith("pacientes");

    cleanup();
    render(<Sidebar {...props({ userRole: "ACCOUNTANT", userPermissions: ["VIEW_CASH"] })} />);
    expect(screen.getByRole("button", { name: /Caja/ })).toBeTruthy();
    expect(screen.queryByRole("button", { name: /Contabilidad/ })).toBeNull();
    expect(screen.queryByRole("button", { name: /Agenda/ })).toBeNull();
  });

  it("opens account actions and invokes configuration and logout callbacks", async () => {
    const onConfigurationClick = vi.fn();
    const onLogout = vi.fn();
    render(<Sidebar {...props({ onConfigurationClick, onLogout })} />);
    await userEvent.click(screen.getByRole("button", { name: /Ana Díaz/ }));
    expect(screen.getByRole("menu", { name: "Opciones de usuario" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Configuración" }));
    expect(onConfigurationClick).toHaveBeenCalledOnce();
    expect(screen.queryByRole("menu")).toBeNull();

    await userEvent.click(screen.getByRole("button", { name: /Ana Díaz/ }));
    await userEvent.click(screen.getByRole("button", { name: "Cerrar sesión" }));
    expect(onLogout).toHaveBeenCalledOnce();
    expect(screen.queryByRole("menu")).toBeNull();
  });

  it("closes the account menu on outside input or Escape and toggles a collapsed sidebar", async () => {
    const setCollapsed = vi.fn();
    render(<Sidebar {...props({ collapsed: true, setCollapsed })} />);
    expect(screen.getByRole("button", { name: "Agenda" }).getAttribute("title")).toBe("Agenda");
    await userEvent.click(screen.getByRole("button", { name: "Expandir sidebar" }));
    expect(setCollapsed).toHaveBeenCalledWith(false);

    await userEvent.click(screen.getByRole("button", { name: /Ana Díaz/ }));
    fireEvent.keyDown(document, { key: "Escape" });
    expect(screen.queryByRole("menu")).toBeNull();
    await userEvent.click(screen.getByRole("button", { name: /Ana Díaz/ }));
    fireEvent.mouseDown(document.body);
    expect(screen.queryByRole("menu")).toBeNull();
  });
});
