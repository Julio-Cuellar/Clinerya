import { afterEach, describe, expect, it, vi } from "vitest";
import { jsPDF } from "jspdf";
import { buildRecommendedTemplate } from "./recommendedTemplates";
import {
  PAGE_HEIGHT_MM,
  PAGE_WIDTH_MM,
  createPagesPdfDocument,
  drawClinicHeaderBlock,
  exportPagesToPdf,
  hexToRgb,
  loadImageAsDataUrl
} from "./pdfExport";
import { parseSchema, type TemplateElement, type TemplateFieldType } from "../types";

function element(type: TemplateFieldType, overrides: Partial<TemplateElement> = {}): TemplateElement {
  return {
    id: `element-${type}`,
    label: `Campo ${type}`,
    type,
    x: 10,
    y: 10,
    width: 280,
    height: 70,
    ...overrides
  };
}

describe("PDF primitives", () => {
  it("converts RGB hex colors and falls back for invalid colors", () => {
    expect(hexToRgb("#A1b2C3")).toEqual([161, 178, 195]);
    expect(hexToRgb("bad")).toEqual([26, 26, 26]);
  });

  it("keeps data images without involving browser canvas APIs", async () => {
    await expect(loadImageAsDataUrl("data:image/png;base64,AAAA")).resolves.toBe("data:image/png;base64,AAAA");
  });

  it("draws a clinic fallback label or its available identity details", () => {
    const doc = new jsPDF();
    drawClinicHeaderBlock(doc, 14, 20, 100, 20, undefined, "Clínica no disponible");
    drawClinicHeaderBlock(doc, 14, 45, 100, 20, {
      name: "Clínica Central",
      legalName: "Clínica Central S.A.",
      addressLine: "Calle 1",
      phone: "555-0100",
      email: "hola@example.test"
    }, "Clínica");
    expect(doc.output()).toContain("Clínica Central S.A.");
  });
});

describe("page PDF export", () => {
  afterEach(() => vi.restoreAllMocks());

  it("renders each editor element type and creates a page per selected template page", async () => {
    const page = {
      id: "page-1",
      canvasHeight: 900,
      elements: [
        element("text", { id: "text", label: "Motivo", color: "#ff0000", backgroundColor: "#ffffff", align: "left", bold: true }),
        element("table", { id: "table", columns: ["Fecha", "Nota"] }),
        element("file", { id: "files" }),
        element("odontogram", { id: "teeth" }),
        element("clinic_header", { id: "clinic" }),
        element("signature_patient", { id: "patient-signature" }),
        element("signature_doctor", { id: "doctor-signature" }),
        element("text", { id: "off-page", y: 5000 }),
        element("table", { id: "empty-table", columns: [] })
      ]
    };
    const doc = await createPagesPdfDocument({
      title: "Expediente",
      pages: [page, { ...page, id: "page-2" }],
      canvasWidthPx: 760,
      answers: {
        text: "Valor capturado",
        table: JSON.stringify([["2025-01-01", "Seguimiento"]]),
        files: JSON.stringify([{ id: "f1", originalFilename: "estudio.pdf", contentType: "application/pdf", sizeBytes: 20, createdAt: "2025-01-01" }]),
        teeth: JSON.stringify({ teeth: { "11": { surfaces: { V: "caries" }, whole: "sano" } } }),
        "patient-signature": "not-json"
      },
      clinicInfo: { name: "Clínica Central", addressLine: "Calle 1", phone: "555-0100" }
    });

    expect(doc?.getNumberOfPages()).toBe(2);
    expect(doc?.output()).toContain("Valor capturado");
    expect(doc?.output()).toContain("estudio.pdf");
  });

  it("returns null for an empty range and sanitizes the saved filename", async () => {
    const page = { id: "page-1", canvasHeight: 0, elements: [] };
    await expect(createPagesPdfDocument({ title: "Vacío", pages: [page], canvasWidthPx: 760, range: { from: 3 } }))
      .resolves.toBeNull();

    await expect(exportPagesToPdf({ title: " Nota clínica / enero! ", pages: [page], canvasWidthPx: 760 }))
      .resolves.toBeUndefined();
  });

  it("keeps standard page dimensions and supports clinical NOM templates", async () => {
    expect(PAGE_WIDTH_MM).toBe(216);
    expect(PAGE_HEIGHT_MM).toBe(279);
    const schema = parseSchema(buildRecommendedTemplate("NOM_004").schemaJson);
    const doc = await createPagesPdfDocument({
      title: "Historia clínica",
      pages: schema.pages,
      canvasWidthPx: 760,
      clinicalLayout: true,
      answers: { nombre: "Paciente", fecha_nacimiento: "2000-01-01", motivo_consulta: "Consulta general" }
    });
    expect(doc?.getNumberOfPages()).toBeGreaterThan(0);
    expect(doc?.output()).toContain("Historia clínica");
  });
});
