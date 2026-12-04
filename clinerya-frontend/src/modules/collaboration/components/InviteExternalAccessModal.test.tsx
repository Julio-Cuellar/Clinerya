// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { InviteExternalAccessModal } from "./InviteExternalAccessModal";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, collaborationApi: { ...actual.collaborationApi, invite: vi.fn(), createTemporaryShare: vi.fn() } };
});

describe("InviteExternalAccessModal", () => {
  beforeEach(() => { vi.clearAllMocks(); });
  afterEach(cleanup);

  it("invites a registered specialist with the selected access level", async () => {
    vi.mocked(api.collaborationApi.invite).mockResolvedValue({ id: "grant-1" } as never);
    const onInvited = vi.fn();
    render(<InviteExternalAccessModal clinicId="c1" patientId="p1" patientLabel="Ana Díaz" onClose={vi.fn()} onInvited={onInvited} />);
    await userEvent.type(screen.getByPlaceholderText("especialista@ejemplo.com"), "  doctor@example.com  ");
    await userEvent.selectOptions(screen.getByLabelText("Nivel de acceso"), "COMMENT");
    await userEvent.click(screen.getByRole("button", { name: "Generar enlace" }));
    await waitFor(() => expect(api.collaborationApi.invite).toHaveBeenCalledWith("c1", "p1", { email: "doctor@example.com", accessLevel: "COMMENT" }));
    expect(screen.getByDisplayValue(`${window.location.origin}/accept-sharing?grantId=grant-1`)).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Aceptar y Cerrar" }));
    expect(onInvited).toHaveBeenCalledOnce();
  });

  it("validates selected temporary sections, creates a scoped link and reports API failures", async () => {
    vi.mocked(api.collaborationApi.createTemporaryShare).mockResolvedValue({ token: "temporary-token" } as never);
    render(<InviteExternalAccessModal clinicId="c1" patientId="p1" patientLabel="Ana Díaz" onClose={vi.fn()} onInvited={vi.fn()} />);
    await userEvent.click(screen.getByRole("button", { name: "Médico Invitado (Sin Registro)" }));
    await userEvent.type(screen.getByPlaceholderText("especialista@ejemplo.com"), "externo@example.com");
    for (const checkbox of screen.getAllByRole("checkbox")) await userEvent.click(checkbox);
    await userEvent.click(screen.getByRole("button", { name: "Generar enlace temporal" }));
    expect(screen.getByText("Selecciona al menos una sección para compartir.")).toBeTruthy();
    await userEvent.click(screen.getAllByRole("checkbox")[0]);
    await userEvent.selectOptions(screen.getByLabelText("Tiempo de validez del enlace"), "15");
    await userEvent.click(screen.getByRole("button", { name: "Generar enlace temporal" }));
    await waitFor(() => expect(api.collaborationApi.createTemporaryShare).toHaveBeenCalledWith("c1", "p1", {
      email: "externo@example.com", daysValid: 15, sections: [expect.any(String)]
    }));
    expect(screen.getByDisplayValue(`${window.location.origin}/share-view?token=temporary-token`)).toBeTruthy();

    cleanup();
    vi.mocked(api.collaborationApi.invite).mockRejectedValue(new Error("fallo"));
    render(<InviteExternalAccessModal clinicId="c1" patientId="p1" patientLabel="Ana Díaz" onClose={vi.fn()} onInvited={vi.fn()} />);
    await userEvent.type(screen.getByPlaceholderText("especialista@ejemplo.com"), "doctor@example.com");
    await userEvent.click(screen.getByRole("button", { name: "Generar enlace" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
  });
});
