// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { UserProfile } from "@modules/auth/types";
import type { ClinicResponse } from "@modules/clinics/types";
import { ClinicSetupScreen } from "./ClinicSetupScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, clinicsApi: { ...actual.clinicsApi, get: vi.fn(), update: vi.fn() }, sessionStore: { ...actual.sessionStore, setUser: vi.fn() } };
});

const user = { id: "u1", fullName: "Ana Díaz", email: "ana@example.com", clinics: [{ id: "c1", name: "Clínica Central" }] } as UserProfile;
const clinic = { id: "c1", name: "Clínica Central", email: "contacto@example.com" } as ClinicResponse;

describe("ClinicSetupScreen", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.clinicsApi.get).mockResolvedValue(clinic);
    vi.mocked(api.clinicsApi.update).mockResolvedValue({ ...clinic, name: "Clínica Norte" });
  });
  afterEach(cleanup);

  it("loads the current clinic, saves its profile and updates the session", async () => {
    const onDone = vi.fn();
    render(<ClinicSetupScreen user={user} onDone={onDone} />);
    expect(await screen.findByDisplayValue("Clínica Central")).toBeTruthy();
    await userEvent.clear(screen.getByLabelText("Nombre de la clínica"));
    await userEvent.type(screen.getByLabelText("Nombre de la clínica"), "Clínica Norte");
    await userEvent.click(screen.getByRole("button", { name: "Guardar y continuar" }));
    await waitFor(() => expect(api.clinicsApi.update).toHaveBeenCalledWith("c1", expect.objectContaining({ name: "Clínica Norte", email: "contacto@example.com" })));
    expect(api.sessionStore.setUser).toHaveBeenCalledWith(expect.objectContaining({ clinics: [expect.objectContaining({ id: "c1", name: "Clínica Norte" })] }));
    expect(onDone).toHaveBeenCalledWith(expect.objectContaining({ clinics: [expect.objectContaining({ name: "Clínica Norte" })] }));
  });

  it("lets the user skip setup and handles an account without a clinic", async () => {
    const onDone = vi.fn();
    render(<ClinicSetupScreen user={{ ...user, clinics: [] }} onDone={onDone} />);
    await userEvent.click(await screen.findByRole("button", { name: "Completar más tarde" }));
    expect(onDone).toHaveBeenCalledWith(expect.objectContaining({ clinics: [] }));
    expect(api.clinicsApi.get).not.toHaveBeenCalled();
    expect(api.clinicsApi.update).not.toHaveBeenCalled();
  });

  it("shows a clinic load failure and still allows correcting and saving the form", async () => {
    vi.mocked(api.clinicsApi.get).mockRejectedValue(new Error("failed"));
    const onDone = vi.fn();
    render(<ClinicSetupScreen user={user} onDone={onDone} />);
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    await userEvent.clear(screen.getByLabelText("Nombre de la clínica"));
    await userEvent.type(screen.getByLabelText("Nombre de la clínica"), "Clínica Norte");
    await userEvent.type(screen.getByLabelText("Correo de contacto"), "contacto@example.com");
    await userEvent.click(screen.getByRole("button", { name: "Guardar y continuar" }));
    await waitFor(() => expect(api.clinicsApi.update).toHaveBeenCalled());
  });
});
