import { describe, expect, it } from "vitest";
import { getClinicOnboardingState } from "./clinicOnboarding";

describe("clinic onboarding progress", () => {
  it("resumes at specialty while clinic profile is missing or unconfigured", () => {
    expect(getClinicOnboardingState(undefined, undefined)).toEqual({
      pending: true,
      resumeStep: 2,
      specialtyDone: false,
      catalogDone: true
    });
    expect(getClinicOnboardingState({ specialty: "SIN_CONFIGURAR" } as never, 5).resumeStep).toBe(2);
  });

  it("resumes at catalog only when a configured profile has none", () => {
    expect(getClinicOnboardingState({ specialty: "ODONTOLOGIA" } as never, 0)).toEqual({
      pending: true,
      resumeStep: 3,
      specialtyDone: true,
      catalogDone: false
    });
    expect(getClinicOnboardingState({ specialty: "ODONTOLOGIA" } as never, 4).pending).toBe(false);
  });

  it("treats loading and profiles without suggested catalogs as complete", () => {
    expect(getClinicOnboardingState({ specialty: "ODONTOLOGIA" } as never, undefined).pending).toBe(false);
    expect(getClinicOnboardingState({ specialty: "OTRA" } as never, 0)).toMatchObject({
      pending: false,
      resumeStep: 4,
      catalogDone: true
    });
  });
});
