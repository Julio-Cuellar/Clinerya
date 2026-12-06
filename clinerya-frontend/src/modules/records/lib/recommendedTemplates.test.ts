import { describe, expect, it } from "vitest";
import { buildRecommendedTemplate } from "./recommendedTemplates";
import { parseSchema } from "../types";

describe("buildRecommendedTemplate", () => {
  it("builds the NOM-013 odontological starter history", () => {
    const template = buildRecommendedTemplate("NOM_013");
    const schema = parseSchema(template.schemaJson);

    expect(template.name).toContain("NOM-013");
    expect(schema.kind).toBe("historia_clinica");
    expect(schema.pages.length).toBeGreaterThan(1);
    expect(JSON.stringify(schema)).toContain("odontograma");
  });

  it("builds the NOM-004 general starter history", () => {
    const template = buildRecommendedTemplate("NOM_004");
    const schema = parseSchema(template.schemaJson);

    expect(template.name).toContain("NOM-004");
    expect(schema.kind).toBe("historia_clinica");
    expect(schema.pages.length).toBeGreaterThan(0);
    expect(template.description).toContain("SSA3-2012");
  });
});
