// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { UserProfile } from "@modules/auth/types";
import { planApi } from "@shared/api/api";
import { OnboardingGate } from "./OnboardingGate";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    planApi: {
      ...actual.planApi,
      clinicPlan: vi.fn(),
      manualAssignmentAvailable: vi.fn()
    }
  };
});

vi.mock("@modules/clinics/screens/ClinicSetupScreen", () => ({ ClinicSetupScreen: () => null }));
vi.mock("./PlanChoiceScreen", () => ({
  PlanChoiceScreen: ({ testTools }: { testTools?: ReactNode }) => <main>{testTools}</main>
}));

function owner(platformAdmin?: boolean): UserProfile {
  return {
    id: "u1",
    email: "ana@example.test",
    fullName: "Ana García",
    emailVerified: true,
    themePreference: "SYSTEM",
    active: true,
    ...(platformAdmin === undefined ? {} : { platformAdmin }),
    clinics: [{ id: "c1", name: "Clínica Norte", role: "CLINIC_ADMIN", permissions: [] }]
  } as UserProfile;
}

describe("OnboardingGate", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    vi.mocked(planApi.clinicPlan).mockResolvedValue({
      hasPlan: false,
      planCode: null,
      planName: null,
      status: null,
      extraUsers: 0,
      extraStorageBytes: 0,
      userLimit: 0,
      roomLimit: 0,
      storageLimitBytes: 0
    });
    vi.mocked(planApi.manualAssignmentAvailable).mockResolvedValue(undefined);
  });
  afterEach(cleanup);

  it("no sondea la asignación manual para un dueño que no es admin de plataforma", async () => {
    render(<OnboardingGate user={owner(false)} setUser={vi.fn()}>Contenido</OnboardingGate>);
    expect(await screen.findByRole("main")).toBeTruthy();
    expect(planApi.manualAssignmentAvailable).not.toHaveBeenCalled();
  });

  it("sondea la asignación manual para un dueño que es admin de plataforma", async () => {
    render(<OnboardingGate user={owner(true)} setUser={vi.fn()}>Contenido</OnboardingGate>);
    expect(await screen.findByRole("main")).toBeTruthy();
    expect(planApi.manualAssignmentAvailable).toHaveBeenCalledTimes(1);
    expect(planApi.manualAssignmentAvailable).toHaveBeenCalledWith("c1");
  });
});
