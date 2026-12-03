import { describe, expect, it } from "vitest";
import {
  ALLERGY_CATEGORY_LABELS,
  ALLERGY_SEVERITY_LABELS,
  CLINICAL_MAPPING_COLUMN_ROLES,
  CONDITION_STATUS_LABELS,
  FONT_FAMILY_OPTIONS,
  FONT_SIZE_OPTIONS,
  fontCssStack,
  fontPdfFamily,
  genFieldId,
  genPageId,
  parseAnswers,
  parseAttachments,
  parseSchema,
  parseTableRows,
  serializeAnswers,
  serializeAttachments,
  serializeSchema,
  serializeTableRows,
  type TemplateElement
} from "./types";

describe("template fonts and identifiers", () => {
  it("maps editor fonts to CSS/PDF and falls back for unknown values", () => {
    expect(fontCssStack("times")).toContain("Times New Roman");
    expect(fontCssStack(undefined)).toBe(FONT_FAMILY_OPTIONS[0].cssStack);
    expect(fontCssStack("missing" as never)).toBe(FONT_FAMILY_OPTIONS[0].cssStack);
    expect(fontPdfFamily("courier")).toBe("courier");
    expect(fontPdfFamily("missing" as never)).toBe("helvetica");
    expect(FONT_SIZE_OPTIONS).toContain(12);
  });

  it("creates unique-shaped page and field ids", () => {
    expect(genPageId()).toMatch(/^page_[a-z0-9]+_[a-z0-9]{6}$/);
    expect(genFieldId()).toMatch(/^field_[a-z0-9]+_[a-z0-9]{6}$/);
  });
});

describe("history template schemas", () => {
  it("defaults empty or invalid JSON to an empty complementary schema", () => {
    expect(parseSchema(undefined).kind).toBe("complementario");
    expect(parseSchema("").pages[0].elements).toEqual([]);
    expect(parseSchema("invalid json").kind).toBe("complementario");
  });

  it("upgrades legacy element schemas and keeps compliance data", () => {
    const element: TemplateElement = { id: "field-1", label: "Motivo", type: "text", x: 0, y: 0, width: 10, height: 10 };
    const legacy = parseSchema(JSON.stringify({ elements: [element], canvasHeight: 720 }));
    expect(legacy).toMatchObject({
      kind: "complementario",
      pages: [{ elements: [element], canvasHeight: 720 }]
    });
    expect(legacy.pages[0].id).toMatch(/^page_/);

    const current = {
      kind: "historia_clinica" as const,
      pages: [{ id: "page-1", elements: [element], canvasHeight: 900 }],
      compliance: { overridden: true, missingSections: ["signatures"] }
    };
    expect(parseSchema(serializeSchema(current))).toEqual(current);
  });
});

describe("answers, tables and attachments", () => {
  it("parses and serializes valid answers while rejecting invalid JSON and primitives", () => {
    const answers = { chiefComplaint: "dolor", consent: "yes" };
    expect(parseAnswers(serializeAnswers(answers))).toEqual(answers);
    expect(parseAnswers(undefined)).toEqual({});
    expect(parseAnswers("null")).toEqual({});
    expect(parseAnswers("not json")).toEqual({});
  });

  it("normalizes empty or invalid table rows and round-trips valid rows", () => {
    expect(parseTableRows(undefined, 0)).toEqual([[""]]);
    expect(parseTableRows("invalid", 2)).toEqual([["", ""]]);
    const rows = [["fecha", "nota"], ["2025-01-01", "seguimiento"]];
    expect(parseTableRows(serializeTableRows(rows), 2)).toEqual(rows);
  });

  it("parses attachment arrays and ignores invalid attachment payloads", () => {
    const attachments = [{ id: "a1", originalFilename: "scan.pdf", contentType: "application/pdf", sizeBytes: 10, createdAt: "2025-01-01" }];
    expect(parseAttachments(serializeAttachments(attachments))).toEqual(attachments);
    expect(parseAttachments(undefined)).toEqual([]);
    expect(parseAttachments("{}" )).toEqual([]);
    expect(parseAttachments("invalid")).toEqual([]);
  });
});

describe("clinical data mapping labels", () => {
  it("keeps mapping roles and review status labels for each clinical-data type", () => {
    expect(CLINICAL_MAPPING_COLUMN_ROLES.ALLERGY).toEqual(["Sustancia", "Reacción", null]);
    expect(ALLERGY_SEVERITY_LABELS.SEVERE).toBe("Severa");
    expect(ALLERGY_CATEGORY_LABELS.DRUG).toBe("Fármaco");
    expect(CONDITION_STATUS_LABELS.ACTIVE).toBe("Activo");
  });
});
