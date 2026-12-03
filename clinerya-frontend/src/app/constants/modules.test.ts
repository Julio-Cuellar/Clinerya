import { describe, expect, it } from "vitest";
import { moduleCopy, modules, mobileRestricted } from "./modules";
import { moduleOnboardingCopy } from "./moduleOnboarding";

describe("module navigation metadata", () => {
  it("provides unique module routes and copy for every module key", () => {
    const keys = modules.map(({ key }) => key);
    expect(new Set(keys).size).toBe(keys.length);
    expect(keys).toContain("agenda");
    expect(moduleCopy.agenda.subtitle).toContain("Citas");
    expect(moduleCopy.pacientes.primary).toBe("+ Nuevo paciente");
    expect(mobileRestricted.has("agenda")).toBe(true);
    expect(mobileRestricted.has("pacientes")).toBe(false);
  });

  it("provides onboarding copy for configured business modules", () => {
    expect(Object.keys(moduleOnboardingCopy).length).toBeGreaterThan(0);
    expect(moduleOnboardingCopy.agenda.title.length).toBeGreaterThan(0);
  });
});
