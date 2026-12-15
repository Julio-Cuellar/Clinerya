// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { PatientResponse } from "@modules/patients/types";
import { TratamientosScreen } from "./TratamientosScreen";

vi.mock("@modules/treatments/components/TreatmentCatalogPanel", () => ({
  TreatmentCatalogPanel: ({ hasClinic, profile }: { hasClinic: boolean; profile: unknown }) => (
    <div>Catálogo clínico: {String(hasClinic)} · perfil {String(Boolean(profile))}</div>
  )
}));
vi.mock("@modules/treatments/components/QuotationsPanel", () => ({
  QuotationsPanel: ({ patient, onChangePatient }: { patient: PatientResponse; onChangePatient: () => void }) => (
    <div>
      <span>Cotizaciones de {patient.firstName} {patient.lastNamePaterno}</span>
      <button type="button" onClick={onChangePatient}>Cambiar paciente</button>
    </div>
  )
}));

const patients = [
  { id: "p1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna", curp: "DILA900101MDFXXX01", phone: "5551234567" },
  { id: "p2", firstName: "Luis", lastNamePaterno: "Mora", lastNameMaterno: "Solís", curp: "MOSL900101HDFXXX02", email: "luis@example.test" }
] as PatientResponse[];

describe("TratamientosScreen", () => {
  afterEach(cleanup);

  it("shows the catalog first and switches to the no-clinic prerequisite", async () => {
    render(<TratamientosScreen hasClinic={false} patients={[]} canSeeQuotations />);
    expect(screen.getByText(/Catálogo clínico: false/)).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cotizaciones" }));
    expect(screen.getByRole("heading", { name: "Elige un paciente" })).toBeTruthy();
    expect(screen.getByText("Necesitas una clínica activa para ver cotizaciones")).toBeTruthy();
  });

  it("filters patients by name or CURP, shows empty matches, and opens quotations", async () => {
    render(<TratamientosScreen clinicId="c1" hasClinic patients={patients} canSeeQuotations />);
    await userEvent.click(screen.getByRole("button", { name: "Cotizaciones" }));
    const search = screen.getByRole("searchbox", { name: "Buscar paciente por nombre o CURP" });
    await userEvent.type(search, "mosl900101");
    expect(screen.getByText("Luis Mora Solís")).toBeTruthy();
    expect(screen.queryByText("Ana Díaz Luna")).toBeNull();

    await userEvent.clear(search);
    await userEvent.type(search, "sin coincidencias");
    expect(screen.getByText("Sin resultados para “sin coincidencias”")).toBeTruthy();
    await userEvent.clear(search);
    fireEvent.click(screen.getByText("Ana Díaz Luna"));
    expect(screen.getByText("Cotizaciones de Ana Díaz")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cambiar paciente" }));
    expect(screen.getByRole("heading", { name: "Elige un paciente" })).toBeTruthy();
  });

  it("explains that a patient is needed when the clinic has none", async () => {
    render(<TratamientosScreen clinicId="c1" hasClinic patients={[]} canSeeQuotations />);
    await userEvent.click(screen.getByRole("button", { name: "Cotizaciones" }));
    expect(screen.getByText("Sin pacientes registrados")).toBeTruthy();
  });
});
