import { describe, expect, it } from "vitest";
import { DEFAULT_CLINIC_PROFILE, getClinicProfile, getClinicProfileFor, SELECTABLE_CLINIC_SPECIALTIES } from "./clinicProfile";

describe("clinic presentation profile", () => {
  it("defaults unknown or absent profile data to dentistry", () => {
    expect(getClinicProfile()).toBe(DEFAULT_CLINIC_PROFILE);
    expect(getClinicProfile(null)).toBe(DEFAULT_CLINIC_PROFILE);
    expect(getClinicProfile("unknown" as never)).toBe(DEFAULT_CLINIC_PROFILE);
    expect(getClinicProfileFor(undefined)).toBe(DEFAULT_CLINIC_PROFILE);
  });

  it("exposes the dental locator only for dentistry", () => {
    expect(getClinicProfile("ODONTOLOGIA").showsClinicalLocator).toBe(true);
    expect(getClinicProfile("ODONTOLOGIA").locatorItemPrefix).toBe("Pieza");
    expect(getClinicProfile("MEDICINA_GENERAL").showsClinicalLocator).toBe(false);
    expect(getClinicProfile("SIN_CONFIGURAR").hasSuggestedCatalog).toBe(false);
    expect(getClinicProfile("OTRA").hasSuggestedCatalog).toBe(false);
  });

  it("offers all selectable specialties except the unconfigured state", () => {
    expect(SELECTABLE_CLINIC_SPECIALTIES).not.toContain("SIN_CONFIGURAR");
    expect(SELECTABLE_CLINIC_SPECIALTIES).toHaveLength(6);
  });
});
