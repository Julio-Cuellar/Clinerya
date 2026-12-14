// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { PatientResponse } from "@modules/patients/types";
import { PatientModal } from "./PatientModal";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, patientsApi: { ...actual.patientsApi, register: vi.fn(), update: vi.fn(), contactConsentText: vi.fn() } };
});

const patient = {
  id: "p1", clinicId: "c1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna",
  dateOfBirth: "1990-01-01", gender: "FEMALE", phone: "5551234567"
} as PatientResponse;

describe("PatientModal", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.patientsApi.contactConsentText).mockResolvedValue({ version: "v1", text: "Consentimiento" } as never);
  });
  afterEach(cleanup);

  it("summarizes and registers a patient with optional address and emergency contact", async () => {
    vi.mocked(api.patientsApi.register).mockResolvedValue(patient);
    const onSaved = vi.fn();
    render(<PatientModal mode="create" clinicId="c1" onClose={vi.fn()} onSaved={onSaved} />);

    await userEvent.type(screen.getByLabelText("Nombre(s)"), "  Ana  ");
    await userEvent.type(screen.getByLabelText("Apellido paterno"), "Díaz");
    await userEvent.type(screen.getByLabelText("Apellido materno"), "Luna");
    await userEvent.type(screen.getByLabelText("Fecha de nacimiento"), "1990-01-01");
    await userEvent.selectOptions(screen.getByLabelText("Género"), "FEMALE");
    await userEvent.type(screen.getByLabelText("Teléfono"), "5551234567");
    await userEvent.type(screen.getByLabelText("Calle y número"), "Av. Reforma");
    await userEvent.type(screen.getByLabelText("Número exterior"), "100");
    await userEvent.type(screen.getByLabelText("Municipio/Alcaldía"), "Cuauhtémoc");
    await userEvent.type(screen.getByLabelText("Contacto de emergencia"), "Luis Díaz");
    await userEvent.type(screen.getByLabelText("Parentesco"), "Hermano");
    await userEvent.type(screen.getByLabelText("Teléfono de emergencia"), "5557654321");
    await userEvent.click(screen.getByRole("button", { name: "Continuar" }));

    expect(screen.getByRole("heading", { name: "¿Los datos son correctos?" })).toBeTruthy();
    expect(screen.getByText("Ana Díaz Luna")).toBeTruthy();
    expect(screen.getByText("Av. Reforma, 100, Cuauhtémoc")).toBeTruthy();
    expect(screen.getByText("Luis Díaz (Hermano) · 5557654321")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Confirmar" }));

    await waitFor(() => expect(api.patientsApi.register).toHaveBeenCalledWith(expect.objectContaining({
      clinicId: "c1",
      firstName: "Ana", gender: "FEMALE", dateOfBirth: "1990-01-01", phone: "5551234567",
      address: expect.objectContaining({ street: "Av. Reforma", outdoorNumber: "100", municipality: "Cuauhtémoc" }),
      emergencyContact: { fullName: "Luis Díaz", relationship: "Hermano", phone: "5557654321" }
    })));
    expect(onSaved).toHaveBeenCalledWith(patient);
  });

  it("ignora confirmaciones síncronas repetidas mientras el alta sigue en curso", async () => {
    let resolveRegister!: (value: PatientResponse) => void;
    vi.mocked(api.patientsApi.register).mockReturnValue(new Promise((resolve) => {
      resolveRegister = resolve;
    }));
    const onSaved = vi.fn();
    render(<PatientModal mode="create" clinicId="c1" onClose={vi.fn()} onSaved={onSaved} />);

    await userEvent.type(screen.getByLabelText("Nombre(s)"), "Ana");
    await userEvent.type(screen.getByLabelText("Apellido paterno"), "Díaz");
    await userEvent.type(screen.getByLabelText("Apellido materno"), "Luna");
    await userEvent.type(screen.getByLabelText("Fecha de nacimiento"), "1990-01-01");
    await userEvent.selectOptions(screen.getByLabelText("Género"), "FEMALE");
    await userEvent.type(screen.getByLabelText("Teléfono"), "5551234567");
    await userEvent.click(screen.getByRole("button", { name: "Continuar" }));

    const confirmButton = screen.getByRole("button", { name: "Confirmar" });
    act(() => {
      fireEvent.click(confirmButton);
      fireEvent.click(confirmButton);
    });

    try {
      expect(api.patientsApi.register).toHaveBeenCalledTimes(1);
    } finally {
      await act(async () => {
        resolveRegister(patient);
      });
    }
    expect(onSaved).toHaveBeenCalledOnce();
  });

  it("permite reintentar el alta después de un error de la API", async () => {
    vi.mocked(api.patientsApi.register).mockRejectedValueOnce(new Error("fallo"));
    vi.mocked(api.patientsApi.register).mockResolvedValueOnce(patient);
    const onSaved = vi.fn();
    render(<PatientModal mode="create" clinicId="c1" onClose={vi.fn()} onSaved={onSaved} />);

    await userEvent.type(screen.getByLabelText("Nombre(s)"), "Ana");
    await userEvent.type(screen.getByLabelText("Apellido paterno"), "Díaz");
    await userEvent.type(screen.getByLabelText("Apellido materno"), "Luna");
    await userEvent.type(screen.getByLabelText("Fecha de nacimiento"), "1990-01-01");
    await userEvent.selectOptions(screen.getByLabelText("Género"), "FEMALE");
    await userEvent.type(screen.getByLabelText("Teléfono"), "5551234567");
    await userEvent.click(screen.getByRole("button", { name: "Continuar" }));
    await userEvent.click(screen.getByRole("button", { name: "Confirmar" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();

    await userEvent.click(screen.getByRole("button", { name: "Confirmar" }));

    await waitFor(() => expect(api.patientsApi.register).toHaveBeenCalledTimes(2));
    expect(onSaved).toHaveBeenCalledOnce();
  });

  it("returns to edit mode after a save error and updates an existing patient", async () => {
    vi.mocked(api.patientsApi.update).mockRejectedValueOnce(new Error("No se pudo actualizar"));
    vi.mocked(api.patientsApi.update).mockResolvedValueOnce({ ...patient, phone: "5550000000" });
    const onSaved = vi.fn();
    render(<PatientModal mode="edit" clinicId="c1" patient={patient} onClose={vi.fn()} onSaved={onSaved} />);

    await userEvent.clear(screen.getByLabelText("Teléfono"));
    await userEvent.type(screen.getByLabelText("Teléfono"), "5550000000");
    await userEvent.click(screen.getByRole("button", { name: "Continuar" }));
    await userEvent.click(screen.getByRole("button", { name: "Confirmar" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Editar" }));
    expect(screen.getByLabelText("Teléfono")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Continuar" }));
    await userEvent.click(screen.getByRole("button", { name: "Confirmar" }));

    await waitFor(() => expect(api.patientsApi.update).toHaveBeenCalledWith("p1", expect.objectContaining({ phone: "5550000000" })));
    expect(onSaved).toHaveBeenCalledOnce();
  });

  it("closes the patient editor from its close action and overlay", () => {
    const onClose = vi.fn();
    const { container } = render(<PatientModal mode="edit" clinicId="c1" patient={patient} onClose={onClose} onSaved={vi.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: "Cerrar" }));
    fireEvent.click(container.querySelector(".modal-overlay")!);
    expect(onClose).toHaveBeenCalledTimes(2);
  });
});
