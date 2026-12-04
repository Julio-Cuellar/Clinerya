// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "@shared/api/api";
import { PrivacyConsentModal } from "./PrivacyConsentModal";
import type { PrivacyConsentResponse } from "@modules/records/types";
import type { PatientResponse } from "@modules/patients/types";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, privacyConsentApi: { ...actual.privacyConsentApi, save: vi.fn() } };
});
vi.mock("@shared/ui/SignaturePad", () => ({
  SignaturePad: ({ onChange }: { onChange: (value: string) => void }) => <button type="button" onClick={() => onChange("data:image/png;base64,signature")}>Dibujar firma de prueba</button>,
  getSignatureImageValue: (value: string) => value.startsWith("data:image/") ? value : null
}));
const patient = { id: "p1", firstName: "Ana", lastNamePaterno: "Díaz", lastNameMaterno: "Luna" } as PatientResponse;
const clinic = { id: "c1", name: "Clínica Norte", legalName: "Servicios Médicos Norte S.C.", addressStreet: "Av. Reforma 10", addressColonia: "Centro", addressMunicipality: "Monterrey", addressState: "Nuevo León", addressZip: "64000", email: "privacidad@clinica.mx" } as never;

describe("PrivacyConsentModal", () => {
  beforeEach(() => { vi.clearAllMocks(); });
  afterEach(cleanup);

  it("validates signer and signature then saves the privacy notice and signature", async () => {
    const consent = { id: "consent-1", patientId: "p1", clinicId: "c1", signerName: "Ana Díaz", signedAt: "2026-12-03T12:00:00", signatureImage: "data:image/png;base64,signature" } as PrivacyConsentResponse;
    vi.mocked(api.privacyConsentApi.save).mockResolvedValue(consent);
    const onClose = vi.fn();
    const onSigned = vi.fn();
    render(<PrivacyConsentModal clinic={clinic} patient={patient} existingConsent={null} onClose={onClose} onSigned={onSigned} />);
    await userEvent.click(screen.getByRole("button", { name: "Firmar Consentimiento" }));
    expect(screen.getByText("Por favor, dibuja la firma para otorgar el consentimiento.")).toBeTruthy();
    await userEvent.clear(screen.getByPlaceholderText("Nombre completo"));
    await userEvent.click(screen.getByRole("button", { name: "Firmar Consentimiento" }));
    expect(screen.getByText("Por favor, ingresa el nombre de la persona que firma.")).toBeTruthy();
    await userEvent.type(screen.getByPlaceholderText("Nombre completo"), " Ana Díaz ");
    await userEvent.click(screen.getByRole("button", { name: "Dibujar firma de prueba" }));
    await userEvent.click(screen.getByRole("button", { name: "Firmar Consentimiento" }));
    expect(api.privacyConsentApi.save).toHaveBeenCalledWith("p1", expect.objectContaining({
      clinicId: "c1", signerName: "Ana Díaz", signatureImage: "data:image/png;base64,signature",
      privacyNoticeText: expect.stringContaining("Servicios Médicos Norte S.C.")
    }));
    expect(api.privacyConsentApi.save).toHaveBeenCalledWith("p1", expect.objectContaining({ privacyNoticeText: expect.stringContaining("Av. Reforma 10, Centro, Monterrey, Nuevo León, C.P. 64000") }));
    expect(onSigned).toHaveBeenCalledWith(consent);
    expect(onClose).toHaveBeenCalledOnce();
  });

  it("displays existing consent metadata, signature and fallbacks", async () => {
    const existing = { id: "consent-1", patientId: "p1", clinicId: "c1", privacyNoticeText: "Aviso firmado", signerName: "Representante", signedAt: "2026-12-03T12:00:00", signatureImage: "data:image/png;base64,signed", signatureImageHash: "0123456789abcdef987654", ipAddress: null, userAgent: null } as PrivacyConsentResponse;
    const onClose = vi.fn();
    render(<PrivacyConsentModal clinic={{ id: "c1", name: "Clínica" } as never} patient={patient} existingConsent={existing} onClose={onClose} onSigned={vi.fn()} />);
    expect(screen.getByText("Aviso firmado")).toBeTruthy();
    expect(screen.getByText("Representante")).toBeTruthy();
    expect(screen.getByText("Local / Desconocida")).toBeTruthy();
    expect(screen.getByText("Desconocido")).toBeTruthy();
    expect(screen.getByAltText("Firma").getAttribute("src")).toBe(existing.signatureImage);
    await userEvent.click(screen.getAllByRole("button", { name: "Cerrar" }).at(-1)!);
    expect(onClose).toHaveBeenCalledOnce();
  });
});
