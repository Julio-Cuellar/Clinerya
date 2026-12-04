import { beforeEach, describe, expect, it, vi } from "vitest";
import type { ClinicResponse } from "@modules/clinics/types";
import type { PatientResponse } from "@modules/patients/types";
import type { QuotationResponse } from "@modules/treatments/quotationTypes";

const { pdf, save, drawHeader, loadImage } = vi.hoisted(() => {
  const text = vi.fn();
  const document = {
    setTextColor: vi.fn(), setFont: vi.fn(), setFontSize: vi.fn(), text,
    setDrawColor: vi.fn(), line: vi.fn(), rect: vi.fn(), splitTextToSize: vi.fn((value: string) => [value]),
    save: vi.fn(), addPage: vi.fn()
  };
  return { pdf: document, save: document.save, drawHeader: vi.fn(), loadImage: vi.fn(async () => "data:image/png;base64,logo") };
});
vi.mock("jspdf", () => ({ jsPDF: vi.fn(function () { return pdf; }) }));
vi.mock("@modules/records/lib/pdfExport", () => ({
  MARGIN_MM: 14, PAGE_HEIGHT_MM: 279, PAGE_WIDTH_MM: 216,
  drawClinicHeaderBlock: drawHeader, loadImageAsDataUrl: loadImage
}));
import { clinicToHeaderInfo, exportQuotationToPdf } from "./quotationPdfExport";
import { DEFAULT_CLINIC_PROFILE } from "@shared/utils/clinicProfile";

const clinic = {
  id: "clinic-1", name: "Clínica Central", legalName: "Central S.A.", addressStreet: "Av. Uno", addressColonia: "Centro",
  addressMunicipality: "Puebla", addressState: "Puebla", addressZip: "72000", phone: "222-0100", email: "contacto@example.test",
  logoUrl: "https://example.test/logo.png", cofeprisPermitNumber: "COFEPRIS-1", responsibleDoctorName: "Dra. Sol",
  responsibleDoctorProfessionalLicense: "1234567"
} as ClinicResponse;
const patient = { id: "patient-1", firstName: "Ana", lastNamePaterno: "López", lastNameMaterno: "Ruiz" } as PatientResponse;
const quotation: QuotationResponse = {
  id: "quote-1", clinicId: "clinic-1", patientId: "patient-1", createdByUserId: "doctor-1", quotationDate: "2026-12-01", validUntil: "2026-12-31", status: "ACCEPTED",
  items: [{ id: "item-1", description: "Limpieza", toothNumber: 11, laborCharge: 800, materials: [], materialsTotal: 200, discountPercentage: 10, progressStatus: "PENDING", subtotal: 900 }],
  grandTotal: 900, notes: "Plan recomendado", createdAt: "2026-12-01", updatedAt: "2026-12-01"
};
beforeEach(() => { vi.clearAllMocks(); loadImage.mockResolvedValue("data:image/png;base64,logo"); });

describe("quotationPdfExport", () => {
  it("maps clinic address and identity fields into the PDF header", () => {
    expect(clinicToHeaderInfo(clinic)).toEqual({
      name: "Clínica Central", legalName: "Central S.A.", addressLine: "Av. Uno, Centro, Puebla, Puebla, 72000",
      phone: "222-0100", email: "contacto@example.test", logoUrl: "https://example.test/logo.png",
      cofeprisPermitNumber: "COFEPRIS-1", responsibleDoctorName: "Dra. Sol", responsibleDoctorProfessionalLicense: "1234567"
    });
    expect(clinicToHeaderInfo({ ...clinic, addressStreet: undefined, addressColonia: undefined, addressMunicipality: undefined, addressState: undefined, addressZip: undefined }).addressLine).toBe("");
  });

  it("exports quotation details, locator, notes and sanitized patient filename", async () => {
    await exportQuotationToPdf({ quotation, patient, clinicInfo: clinicToHeaderInfo(clinic), profile: DEFAULT_CLINIC_PROFILE });
    expect(loadImage).toHaveBeenCalledWith("https://example.test/logo.png");
    expect(drawHeader).toHaveBeenCalledWith(pdf, 14, 14, 95, 22, expect.objectContaining({ logoDataUrl: "data:image/png;base64,logo" }), "Clínica");
    const textValues = pdf.text.mock.calls.map(([value]) => value).flat();
    expect(textValues).toEqual(expect.arrayContaining([
      "Cotización de tratamiento", "Fecha: 2026-12-01", "Estado: Aceptada", "Vigente hasta: 2026-12-31",
      "Paciente: Ana López Ruiz", "11", "10%", "Total general: $900.00", "Notas:", "Plan recomendado"
    ]));
    expect(save).toHaveBeenCalledWith("Cotizacion_Ana_López_Ruiz_2026-12-01.pdf");
  });

  it("exports without clinic branding and uses a dash for an unspecified tooth", async () => {
    await exportQuotationToPdf({ quotation: { ...quotation, validUntil: undefined, notes: undefined, items: [{ ...quotation.items[0], toothNumber: undefined }] }, patient: { ...patient, firstName: "   ", lastNamePaterno: "", lastNameMaterno: "" } as PatientResponse });
    expect(drawHeader).toHaveBeenCalledWith(pdf, 14, 14, 95, 22, undefined, "Clínica");
    expect(loadImage).not.toHaveBeenCalled();
    const textValues = pdf.text.mock.calls.map(([value]) => value).flat();
    expect(textValues).toContain("—");
    expect(save).toHaveBeenCalledWith("Cotizacion_paciente_2026-12-01.pdf");
  });
});
