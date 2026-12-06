// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import type { ExternalCalendarEventResponse } from "@modules/agenda/integrationsTypes";
import { ExternalEventTriageModal } from "./ExternalEventTriageModal";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, integrationsApi: { ...actual.integrationsApi, linkExternalEvent: vi.fn(), dismissExternalEvent: vi.fn() } };
});

const event: ExternalCalendarEventResponse = {
  id: "event-1", clinicId: "c1", staffId: "d1", googleEventId: "google-1", summary: "Cita importada",
  description: "Agendada desde Google", startTime: "2027-01-15T10:00:00", endTime: "2027-01-15T10:30:00",
  status: "PENDING_REVIEW", linkedAppointmentId: null, createdAt: "2027-01-01T00:00:00", updatedAt: "2027-01-01T00:00:00"
};
const patient = { id: "p1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna" };

describe("ExternalEventTriageModal", () => {
  beforeEach(() => vi.clearAllMocks());
  afterEach(cleanup);

  it("links an imported event with the selected patient and trimmed reason", async () => {
    vi.mocked(api.integrationsApi.linkExternalEvent).mockResolvedValue({} as never);
    const onSaved = vi.fn();
    render(<ExternalEventTriageModal clinicId="c1" event={event} patients={[patient] as never} onClose={vi.fn()} onSaved={onSaved} />);
    expect(screen.getByText("Agendada desde Google")).toBeTruthy();
    await userEvent.selectOptions(screen.getByLabelText("Paciente (Opcional)"), "p1");
    fireEvent.change(screen.getByLabelText("Motivo de la Cita"), { target: { value: "  Primera consulta  " } });
    await userEvent.click(screen.getByRole("button", { name: "Agendar Cita" }));

    await waitFor(() => expect(api.integrationsApi.linkExternalEvent).toHaveBeenCalledWith("c1", "event-1", { patientId: "p1", reason: "Primera consulta" }));
    expect(onSaved).toHaveBeenCalledOnce();
  });

  it("allows an unassigned event and displays link failures", async () => {
    vi.mocked(api.integrationsApi.linkExternalEvent).mockRejectedValue(new Error("Error externo"));
    render(<ExternalEventTriageModal clinicId="c1" event={{ ...event, summary: null, description: null }} patients={[]} onClose={vi.fn()} onSaved={vi.fn()} />);
    expect(screen.getByText("(Sin título)")).toBeTruthy();
    await userEvent.type(screen.getByLabelText("Motivo de la Cita"), "Consulta nueva");
    await userEvent.click(screen.getByRole("button", { name: "Agendar Cita" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    expect(api.integrationsApi.linkExternalEvent).toHaveBeenCalledWith("c1", "event-1", { patientId: undefined, reason: "Consulta nueva" });
  });

  it("honors dismiss cancellation and then reports dismissal errors", async () => {
    const confirm = vi.fn().mockReturnValueOnce(false).mockReturnValueOnce(true);
    vi.stubGlobal("confirm", confirm);
    vi.mocked(api.integrationsApi.dismissExternalEvent).mockRejectedValue(new Error("No disponible"));
    render(<ExternalEventTriageModal clinicId="c1" event={event} patients={[]} onClose={vi.fn()} onSaved={vi.fn()} />);

    await userEvent.click(screen.getByRole("button", { name: "Descartar" }));
    expect(api.integrationsApi.dismissExternalEvent).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole("button", { name: "Descartar" }));
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    expect(api.integrationsApi.dismissExternalEvent).toHaveBeenCalledWith("c1", "event-1");
  });
});
