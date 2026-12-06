// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { HistoryVersionsModal } from "./HistoryVersionsModal";
import type { MedicalHistoryVersionResponse } from "@modules/records/types";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, medicalHistoryApi: { ...actual.medicalHistoryApi, getVersion: vi.fn() } };
});
const versions = [1, 2].map((version) => ({ id: `v${version}`, medicalHistoryId: "h1", version, answersJson: JSON.stringify({ motivo: `respuesta ${version}` }), changedByUserId: "u1", changedByUserName: "Ana", ipAddress: null, createdAt: `2026-12-0${version}T10:00:00` })) as MedicalHistoryVersionResponse[];

describe("HistoryVersionsModal", () => {
  beforeEach(() => vi.clearAllMocks());
  afterEach(cleanup);

  it("loads and compares two versions in chronological order", async () => {
    vi.mocked(api.medicalHistoryApi.getVersion).mockImplementation(async (_patient, _template, version) => ({ answersJson: JSON.stringify({ answer: `${version}` }) } as never));
    const onClose = vi.fn();
    const onCompareVersions = vi.fn();
    render(<HistoryVersionsModal versions={versions} patientId="p1" templateId="t1" clinicId="c1" onClose={onClose} onViewVersion={vi.fn()} onCompareVersions={onCompareVersions} />);
    await userEvent.click(screen.getByRole("button", { name: "Comparar Cambios" }));
    expect(screen.getByText("Por favor, selecciona dos versiones para comparar.")).toBeTruthy();
    const selects = screen.getAllByRole("combobox");
    await userEvent.selectOptions(selects[0], "2");
    await userEvent.selectOptions(selects[1], "2");
    await userEvent.click(screen.getByRole("button", { name: "Comparar Cambios" }));
    expect(screen.getByText("Debes seleccionar dos versiones diferentes.")).toBeTruthy();
    await userEvent.selectOptions(selects[0], "1");
    await userEvent.click(screen.getByRole("button", { name: "Comparar Cambios" }));
    await waitFor(() => expect(onCompareVersions).toHaveBeenCalledWith({ answer: "1" }, { answer: "2" }, 1, 2));
    expect(api.medicalHistoryApi.getVersion).toHaveBeenNthCalledWith(1, "p1", "t1", 1, "c1");
    expect(onClose).toHaveBeenCalledOnce();
  });

  it("views a selected version and reports failed reads and comparisons", async () => {
    vi.mocked(api.medicalHistoryApi.getVersion).mockResolvedValue({ answersJson: "invalid json" } as never);
    const onViewVersion = vi.fn();
    const onClose = vi.fn();
    const renderModal = () => render(<HistoryVersionsModal versions={versions} patientId="p1" templateId="t1" clinicId="c1" onClose={onClose} onViewVersion={onViewVersion} onCompareVersions={vi.fn()} />);
    renderModal();
    await userEvent.click(screen.getAllByRole("button", { name: "Ver" })[0]);
    expect(onViewVersion).toHaveBeenCalledWith({}, 1);
    expect(onClose).toHaveBeenCalledOnce();
    cleanup();
    vi.mocked(api.medicalHistoryApi.getVersion).mockRejectedValue(new Error("fallo"));
    renderModal();
    await userEvent.click(screen.getAllByRole("button", { name: "Ver" })[0]);
    expect(await screen.findByText("Ocurrió un error al cargar la versión seleccionada.")).toBeTruthy();
    const selects = screen.getAllByRole("combobox");
    await userEvent.selectOptions(selects[0], "1");
    await userEvent.selectOptions(selects[1], "2");
    await userEvent.click(screen.getByRole("button", { name: "Comparar Cambios" }));
    expect(await screen.findByText("Ocurrió un error al cargar las versiones para comparar.")).toBeTruthy();
  });
});
