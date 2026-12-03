// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { NotificationCenter } from "./NotificationCenter";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    notificationsApi: {
      ...actual.notificationsApi,
      list: vi.fn(), markRead: vi.fn(), markAllRead: vi.fn()
    }
  };
});

const unread = {
  id: "n1", sourceModule: "agenda", sourceKey: "a1", severity: "WARNING",
  title: "Cita reprogramada", message: "La cita cambió de horario", actionPath: "/agenda",
  createdAt: "2026-06-01T12:00:00Z", readAt: null
} as const;
const read = {
  id: "n2", sourceModule: "records", sourceKey: "p1", severity: "INFO",
  title: "Expediente actualizado", message: "Se agregó una nota", actionPath: null,
  createdAt: "2026-06-01T10:00:00Z", readAt: "2026-06-01T10:05:00Z"
} as const;

describe("NotificationCenter", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.notificationsApi.list).mockResolvedValue({ items: [unread, read], unreadCount: 1 } as never);
    vi.mocked(api.notificationsApi.markRead).mockResolvedValue(undefined);
    vi.mocked(api.notificationsApi.markAllRead).mockResolvedValue(undefined);
  });
  afterEach(cleanup);

  it("loads notifications, marks one read and navigates to its action", async () => {
    const popstate = vi.fn();
    window.addEventListener("popstate", popstate);
    render(<NotificationCenter clinicId="clinic-1" />);
    await waitFor(() => expect(api.notificationsApi.list).toHaveBeenCalledWith("clinic-1"));
    expect(screen.getByLabelText("Abrir notificaciones").textContent).toContain("1");
    await userEvent.click(screen.getByRole("button", { name: "Abrir notificaciones" }));
    expect(await screen.findByRole("region", { name: "Centro de notificaciones" })).toBeTruthy();
    expect(screen.getByText("1 sin leer")).toBeTruthy();
    expect(screen.getByText("Cita reprogramada")).toBeTruthy();
    expect(screen.getByText("Expediente actualizado")).toBeTruthy();

    await userEvent.click(screen.getByRole("button", { name: /Cita reprogramada/ }));

    await waitFor(() => expect(api.notificationsApi.markRead).toHaveBeenCalledWith("clinic-1", "n1"));
    expect(window.location.pathname).toBe("/agenda");
    expect(popstate).toHaveBeenCalledOnce();
    expect(screen.queryByRole("region", { name: "Centro de notificaciones" })).toBeNull();
    window.removeEventListener("popstate", popstate);
  });

  it("marks all notifications read and refreshes the list", async () => {
    render(<NotificationCenter clinicId="clinic-1" />);
    await userEvent.click(await screen.findByRole("button", { name: "Abrir notificaciones" }));
    await userEvent.click(screen.getByRole("button", { name: "Marcar leídas" }));
    await waitFor(() => expect(api.notificationsApi.markAllRead).toHaveBeenCalledWith("clinic-1"));
    expect(screen.getByText("0 sin leer")).toBeTruthy();
    expect((screen.getByRole("button", { name: "Marcar leídas" }) as HTMLButtonElement).disabled).toBe(true);

    await userEvent.click(screen.getByRole("button", { name: "Actualizar notificaciones" }));
    await waitFor(() => expect(api.notificationsApi.list).toHaveBeenCalledTimes(2));
  });

  it("shows load and action failures and renders an empty state without a clinic", async () => {
    vi.mocked(api.notificationsApi.list).mockRejectedValueOnce(new Error("offline"));
    const { rerender } = render(<NotificationCenter clinicId="clinic-1" />);
    await userEvent.click(await screen.findByRole("button", { name: "Abrir notificaciones" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();

    vi.mocked(api.notificationsApi.list).mockResolvedValue({ items: [unread], unreadCount: 1 } as never);
    await userEvent.click(screen.getByRole("button", { name: "Actualizar notificaciones" }));
    vi.mocked(api.notificationsApi.markRead).mockRejectedValueOnce(new Error("offline"));
    await userEvent.click(await screen.findByRole("button", { name: /Cita reprogramada/ }));
    await waitFor(() => expect(api.notificationsApi.markRead).toHaveBeenCalled());
    await userEvent.click(screen.getByRole("button", { name: "Abrir notificaciones" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();

    rerender(<NotificationCenter />);
    expect(await screen.findByText("No hay notificaciones pendientes.")).toBeTruthy();
  });
});
