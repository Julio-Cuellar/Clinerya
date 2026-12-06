// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { ManageTemporarySharesModal } from "./ManageTemporarySharesModal";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, collaborationApi: { ...actual.collaborationApi, listTemporaryShares: vi.fn(), revokeTemporaryShare: vi.fn() } };
});
const activeShare = { id: "share-1", clinicId: "c1", patientId: "p1", email: "externo@example.com", sections: ["clinical_history", "clinical_notes"], createdAt: "2026-12-01T10:00:00", expiresAt: "2099-12-01T10:00:00", lastAccessedAt: null, accessCount: 2 };
const expiredShare = { ...activeShare, id: "share-2", email: "caducado@example.com", sections: ["unknown_section"], expiresAt: "2020-01-01T10:00:00", lastAccessedAt: "2020-01-02T10:00:00", accessCount: 0 };

describe("ManageTemporarySharesModal", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.collaborationApi.listTemporaryShares).mockResolvedValue([activeShare, expiredShare] as never);
    vi.mocked(api.collaborationApi.revokeTemporaryShare).mockResolvedValue(undefined as never);
  });
  afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

  it("lists active and expired links, refreshes, respects cancellation and revokes a share", async () => {
    vi.stubGlobal("confirm", vi.fn().mockReturnValueOnce(false).mockReturnValueOnce(true));
    const onClose = vi.fn();
    render(<ManageTemporarySharesModal clinicId="c1" patientId="p1" patientLabel="Ana Díaz" onClose={onClose} />);
    expect(await screen.findByText("externo@example.com")).toBeTruthy();
    expect(screen.getByText("Expirado")).toBeTruthy();
    expect(screen.getByText("2 activos")).toBeTruthy();
    await userEvent.click(screen.getAllByRole("button", { name: "Revocar" })[0]);
    expect(api.collaborationApi.revokeTemporaryShare).not.toHaveBeenCalled();
    await userEvent.click(screen.getAllByRole("button", { name: "Revocar" })[0]);
    await waitFor(() => expect(api.collaborationApi.revokeTemporaryShare).toHaveBeenCalledWith("c1", "p1", "share-1"));
    expect(screen.queryByText("externo@example.com")).toBeNull();
    await userEvent.click(screen.getByRole("button", { name: "Actualizar" }));
    expect(await screen.findByText("externo@example.com")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Cerrar" }));
    expect(onClose).toHaveBeenCalledOnce();
  });

  it("shows load errors and failed revocations", async () => {
    vi.mocked(api.collaborationApi.listTemporaryShares).mockRejectedValueOnce(new Error("fallo"));
    render(<ManageTemporarySharesModal clinicId="c1" patientId="p1" patientLabel="Ana" onClose={vi.fn()} />);
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Actualizar" }));
    await screen.findByText("externo@example.com");
    vi.stubGlobal("confirm", vi.fn(() => true));
    vi.mocked(api.collaborationApi.revokeTemporaryShare).mockRejectedValue(new Error("fallo"));
    await userEvent.click(screen.getAllByRole("button", { name: "Revocar" })[0]);
    expect(await screen.findByText("Ocurrió un error inesperado.")).toBeTruthy();
  });
});
