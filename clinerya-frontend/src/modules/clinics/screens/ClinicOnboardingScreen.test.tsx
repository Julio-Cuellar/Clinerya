// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { ClinicResponse } from "@modules/clinics/types";
import { ClinicOnboardingScreen } from "./ClinicOnboardingScreen";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    clinicsApi: { ...actual.clinicsApi, update: vi.fn(), updateSpecialty: vi.fn() },
    historyTemplatesApi: { ...actual.historyTemplatesApi, list: vi.fn(), create: vi.fn() },
    treatmentCatalogApi: { ...actual.treatmentCatalogApi, seed: vi.fn() },
    staffApi: { ...actual.staffApi, invite: vi.fn() }
  };
});

const clinic = { id: "c1", name: "Clínica Central", specialty: "SIN_CONFIGURAR" } as ClinicResponse;

function renderOnboarding(overrides: Partial<React.ComponentProps<typeof ClinicOnboardingScreen>> = {}) {
  const onClinicUpdated = vi.fn();
  const onCatalogSeeded = vi.fn();
  const onClose = vi.fn();
  render(<ClinicOnboardingScreen clinic={clinic} onClinicUpdated={onClinicUpdated} onCatalogSeeded={onCatalogSeeded} onClose={onClose} {...overrides} />);
  return { onClinicUpdated, onCatalogSeeded, onClose };
}

describe("ClinicOnboardingScreen", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.historyTemplatesApi.list).mockResolvedValue([] as never);
    vi.mocked(api.clinicsApi.update).mockResolvedValue({ ...clinic, name: "Clínica Norte" } as never);
    vi.mocked(api.clinicsApi.updateSpecialty).mockResolvedValue({ ...clinic, specialty: "ODONTOLOGIA" } as never);
    vi.mocked(api.treatmentCatalogApi.seed).mockResolvedValue({ created: 4, skipped: 1 } as never);
    vi.mocked(api.historyTemplatesApi.create).mockResolvedValue({} as never);
    vi.mocked(api.staffApi.invite).mockResolvedValue({} as never);
  });
  afterEach(cleanup);

  it("saves clinic profile fields and advances to the specialty step", async () => {
    const { onClinicUpdated } = renderOnboarding();
    await userEvent.click(screen.getByRole("button", { name: /1Datos de la clínica/ }));
    await userEvent.clear(screen.getByLabelText("Nombre de la clínica"));
    await userEvent.type(screen.getByLabelText("Nombre de la clínica"), "Clínica Norte");
    await userEvent.type(screen.getByLabelText("Correo de contacto"), "contacto@clinica.test");
    await userEvent.click(screen.getByRole("button", { name: "Guardar y continuar" }));
    await waitFor(() => expect(api.clinicsApi.update).toHaveBeenCalledWith("c1", expect.objectContaining({ name: "Clínica Norte" })));
    expect(onClinicUpdated).toHaveBeenCalled();
    expect(await screen.findByText("¿A qué se dedica esta clínica?")).toBeTruthy();
  });

  it("requires a specialty before allowing the clinic to continue", async () => {
    renderOnboarding();
    expect(await screen.findByText("¿A qué se dedica esta clínica?")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Guardar y continuar" }));
    expect(screen.getByText("Elige una especialidad para continuar.")).toBeTruthy();
  });

  it("seeds the selected specialty catalog and recommended history template", async () => {
    const { onCatalogSeeded } = renderOnboarding({ clinic: { ...clinic, specialty: "ODONTOLOGIA" } as ClinicResponse, catalogItemCount: 0 });
    expect(await screen.findByText("Esto es lo que vamos a crear")).toBeTruthy();
    await userEvent.click(await screen.findByRole("button", { name: "Crear y continuar" }));
    await waitFor(() => expect(api.treatmentCatalogApi.seed).toHaveBeenCalledWith("c1"));
    expect(api.historyTemplatesApi.create).toHaveBeenCalledWith("c1", expect.objectContaining({ name: expect.any(String) }));
    expect(onCatalogSeeded).toHaveBeenCalledWith(5);
    expect(await screen.findByRole("heading", { name: "Invita a tu equipo" })).toBeTruthy();
  });

  it("does not duplicate an existing history template and invites teammates", async () => {
    vi.mocked(api.historyTemplatesApi.list).mockResolvedValue([{ active: true, schemaJson: JSON.stringify({ kind: "historia_clinica" }) }] as never);
    renderOnboarding({ clinic: { ...clinic, specialty: "MEDICINA_GENERAL" } as ClinicResponse, catalogItemCount: 3 });
    expect(await screen.findByRole("heading", { name: "Invita a tu equipo" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Catálogo y plantilla" }));
    expect(screen.getByText("Esta clínica ya tiene una historia clínica; no se crea otra.")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: /4Invita a tu equipo/ }));
    await userEvent.click(screen.getByRole("button", { name: "Invitar" }));
    expect(screen.getByText("Escribe un correo para enviar la invitación.")).toBeTruthy();
    await userEvent.type(screen.getByPlaceholderText("nombre@clinica.com"), "doc@example.com");
    await userEvent.selectOptions(screen.getByLabelText("Rol"), "RECEPTIONIST");
    await userEvent.click(screen.getByRole("button", { name: "Invitar" }));
    await waitFor(() => expect(api.staffApi.invite).toHaveBeenCalledWith("c1", { email: "doc@example.com", role: "RECEPTIONIST" }));
    expect(await screen.findByText("Invitaciones enviadas: doc@example.com")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Terminar" }));
  });
});
