// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { UserProfile } from "@modules/auth/types";
import { authApi, planApi, sessionStore } from "@shared/api/api";
import App from "./App";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    planApi: { ...actual.planApi, clinicPlan: vi.fn(), manualAssignmentAvailable: vi.fn() },
    sessionStore: { ...actual.sessionStore, getUser: vi.fn(), getAccessToken: vi.fn(), setUser: vi.fn(), clear: vi.fn() }
  };
});
vi.mock("@app/AppShell", () => ({ AppShell: () => <div>Authenticated app shell</div> }));
vi.mock("@modules/auth/screens/AuthScreen", () => ({ AuthScreen: ({ onAuthenticated, onVerifiedAndAuthenticated }: any) => <div>Login screen<button onClick={() => onAuthenticated(profile)}>Login as user</button><button onClick={() => onVerifiedAndAuthenticated(profile)}>Verify account</button></div> }));
vi.mock("@modules/billing/screens/PlanChoiceScreen", () => ({ PlanChoiceScreen: ({ autoPlan }: any) => <div>Plan choice {autoPlan ?? "sin plan"}</div> }));
vi.mock("@modules/clinics/screens/ClinicSetupScreen", () => ({ ClinicSetupScreen: ({ onDone }: any) => <div>Clinic setup<button onClick={() => onDone(profile)}>Finish setup</button></div> }));
vi.mock("@modules/auth/screens/ConfirmStaffScreen", () => ({ ConfirmStaffScreen: () => <div>Confirm staff route</div> }));
vi.mock("@modules/auth/screens/PasswordResetScreen", () => ({ PasswordResetScreen: () => <div>Password reset route</div> }));
vi.mock("@modules/collaboration/screens/AcceptSharingScreen", () => ({ AcceptSharingScreen: () => <div>Accept sharing route</div> }));
vi.mock("@modules/collaboration/screens/ShareViewScreen", () => ({ ShareViewScreen: () => <div>Share view route</div> }));

const profile: UserProfile = {
  id: "u1", email: "ana@example.test", fullName: "Ana García", emailVerified: true,
  themePreference: "SYSTEM", active: true,
  clinics: [{ id: "c1", name: "Clínica Norte", role: "CLINIC_ADMIN", permissions: [] }]
};

const activePlan = {
  hasPlan: true, planCode: "PLUS", planName: "Plus", status: "ACTIVE", extraUsers: 0, extraStorageBytes: 0,
  userLimit: 3, roomLimit: 1, storageLimitBytes: 1
} as const;

describe("App route and session orchestration", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    window.history.replaceState({}, "", "/");
    vi.mocked(sessionStore.getUser).mockReturnValue(null);
    vi.mocked(sessionStore.getAccessToken).mockReturnValue(null);
    vi.mocked(planApi.clinicPlan).mockResolvedValue({ ...activePlan });
    vi.mocked(planApi.manualAssignmentAvailable).mockRejectedValue(new Error("no disponible"));
  });
  afterEach(cleanup);

  const withoutPlan = () => vi.mocked(planApi.clinicPlan).mockResolvedValue({ ...activePlan, hasPlan: false, planCode: null, planName: null, status: null });

  it("asks a verified owner without a plan to choose one before anything else", async () => {
    withoutPlan();
    render(<App />);
    await userEvent.click(screen.getByRole("button", { name: "Verify account" }));
    expect(await screen.findByText("Plan choice sin plan")).toBeTruthy();
    expect(screen.queryByText("Clinic setup")).toBeNull();
  });

  it("remembers the plan from the registration link and sends the verified owner straight to it", async () => {
    withoutPlan();
    window.history.replaceState({}, "", "/?register=true&plan=PRO");
    render(<App />);
    await userEvent.click(screen.getByRole("button", { name: "Verify account" }));
    expect(await screen.findByText("Plan choice PRO")).toBeTruthy();
  });

  it("ignores an unknown plan in the link", async () => {
    withoutPlan();
    window.history.replaceState({}, "", "/?register=true&plan=GOLD");
    render(<App />);
    await userEvent.click(screen.getByRole("button", { name: "Verify account" }));
    expect(await screen.findByText("Plan choice sin plan")).toBeTruthy();
  });

  it("authenticates, handles first-time clinic setup and persists appearance", async () => {
    render(<App />);
    expect(screen.getByText("Login screen")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Verify account" }));
    expect(await screen.findByText("Clinic setup")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Finish setup" }));
    expect(screen.getByText("Authenticated app shell")).toBeTruthy();
    await waitFor(() => expect(localStorage.getItem("medicloud.theme")).toBe("light"));
    expect(localStorage.getItem("medicloud.color-palette")).toBe("default");
  });

  it("hydrates an authenticated session from the API and clears rejected sessions", async () => {
    vi.mocked(sessionStore.getAccessToken).mockReturnValue("access");
    vi.mocked(authApi.me).mockResolvedValue(profile);
    render(<App />);
    await waitFor(() => expect(screen.getByText("Authenticated app shell")).toBeTruthy());
    expect(sessionStore.setUser).toHaveBeenCalledWith(profile);
    cleanup();
    vi.mocked(sessionStore.getUser).mockReturnValue(null);
    vi.mocked(authApi.me).mockRejectedValue(new Error("expired"));
    render(<App />);
    await waitFor(() => expect(sessionStore.clear).toHaveBeenCalled());
    expect(screen.getByText("Login screen")).toBeTruthy();
  });

  it.each([
    ["/confirm-staff?token=x", "Confirm staff route"],
    ["/reset-password?token=x", "Password reset route"],
    ["/accept-sharing?token=x", "Accept sharing route"],
    ["/share-view?id=x", "Share view route"],
    ["/terminos", "Términos y condiciones"],
    ["/privacidad", "Política de privacidad"]
  ])("dispatches the public route %s", (path, heading) => {
    window.history.replaceState({}, "", path);
    render(<App />);
    expect(screen.getAllByText(heading).length).toBeGreaterThan(0);
  });
});
