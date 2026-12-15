// @vitest-environment jsdom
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
import { ODONTOLOGY_FIELD_IDS } from "../constants/nomOdontologyTemplate";

// En Node jsPDF.save escribe en el directorio actual: se sustituye para no dejar un PDF en el repositorio.
const savePdf = vi.hoisted(() => vi.fn());
vi.mock("jspdf", async (importOriginal) => {
  const actual = await importOriginal<typeof import("jspdf")>();
  return {
    ...actual,
    jsPDF: function (options?: ConstructorParameters<typeof actual.jsPDF>[0]) {
      const doc = new actual.jsPDF(options);
      doc.save = savePdf;
      return doc;
    }
  };
});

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

  it("short-circuits an empty PDF range without saving a file", async () => {
    const page = { id: "page-1", canvasHeight: 0, elements: [] };
    await expect(createPagesPdfDocument({ title: "Vacío", pages: [page], canvasWidthPx: 760, range: { from: 3 } }))
      .resolves.toBeNull();

    await expect(exportPagesToPdf({ title: "Nota clínica", pages: [page], canvasWidthPx: 760, range: { from: 3 } }))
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


describe("odontology and browser PDF export paths", () => {
  afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

  it("renders a complete NOM-013 template in declared order, including dental findings and signatures", async () => {
    const pages = parseSchema(buildRecommendedTemplate("NOM_013").schemaJson).pages;
    const elements = pages.flatMap((page) => page.elements);
    const answers: Record<string, string> = {};
    elements.forEach((field) => {
      if (field.type === "table") {
        answers[field.id] = JSON.stringify([field.columns?.map((_, index) => `Dato ${index + 1}`) ?? []]);
      } else if (field.type === "odontogram") {
        answers[field.id] = JSON.stringify({ teeth: {
          "11": { surfaces: { V: "caries", O: "obturado" }, whole: "sano" },
          "12": { surfaces: {}, whole: "ausente" },
          "13": { surfaces: {}, whole: "extraccion_indicada" },
          "14": { surfaces: {}, whole: "corona" }
        } });
      } else if (field.type === "file") {
        answers[field.id] = JSON.stringify([{ id: "attachment-1", originalFilename: "radiografia.png", contentType: "image/png", sizeBytes: 500, createdAt: "2025-01-01" }]);
      } else if (field.type === "signature_patient" || field.type === "signature_doctor") {
        answers[field.id] = "data:image/png;base64,AAAA";
      } else {
        answers[field.id] = "Respuesta clínica";
      }
    });
    const doc = await createPagesPdfDocument({
      title: "Expediente odontológico", pages, canvasWidthPx: 760, answers,
      clinicalLayout: true,
      clinicInfo: { name: "Clínica Dental", legalName: "Clínica Dental S.A.", addressLine: "Av. Central", phone: "555-0900", email: "contacto@example.test" }
    });
    expect(doc?.getNumberOfPages()).toBeGreaterThan(1);
    expect(doc?.output()).toContain("Arcada superior");
    expect(doc?.output()).toContain("Extracción indicada");
    expect(doc?.output()).toContain("Clínica Dental S.A.");
  });

  it("converts loaded image URLs through canvas and safely returns null on image errors", async () => {
    class GoodImage {
      naturalWidth = 32;
      naturalHeight = 16;
      onload: (() => void) | null = null;
      onerror: (() => void) | null = null;
      set crossOrigin(_value: string) {}
      set src(_value: string) { this.onload?.(); }
    }
    vi.stubGlobal("Image", GoodImage);
    const context = { drawImage: vi.fn() };
    vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue(context as unknown as CanvasRenderingContext2D);
    vi.spyOn(HTMLCanvasElement.prototype, "toDataURL").mockReturnValue("data:image/png;base64,converted");
    await expect(loadImageAsDataUrl("https://example.test/logo.png")).resolves.toBe("data:image/png;base64,converted");
    expect(context.drawImage).toHaveBeenCalledOnce();

    class BadImage extends GoodImage { set src(_value: string) { this.onerror?.(); } }
    vi.stubGlobal("Image", BadImage);
    await expect(loadImageAsDataUrl("https://example.test/missing.png")).resolves.toBeNull();
  });

  it("saves a selected page range with a safe filename", async () => {
    const pages = [0, 1, 2].map((n) => ({ id: `p${n}`, canvasHeight: 100, elements: [element("text", { id: `field-${n}` })] }));
    await expect(exportPagesToPdf({ title: "  Evolución / 2025!  ", pages, canvasWidthPx: 760, range: { from: 2, to: 2 } })).resolves.toBeUndefined();
    expect(savePdf).toHaveBeenCalledExactlyOnceWith("Evolución_2025.pdf");
  });
});
