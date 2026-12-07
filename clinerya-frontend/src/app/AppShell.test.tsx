// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { UserProfile } from "@modules/auth/types";
import * as api from "@shared/api/api";
import { AppShell } from "./AppShell";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return {
    ...actual,
    authApi: { ...actual.authApi, logout: vi.fn() },
    clinicsApi: { ...actual.clinicsApi, list: vi.fn() },
    patientsApi: { ...actual.patientsApi, listByClinic: vi.fn() },
    ticketsApi: { ...actual.ticketsApi, listPendingAppointmentCharges: vi.fn() },
    treatmentCatalogApi: { ...actual.treatmentCatalogApi, list: vi.fn() },
    sessionStore: { ...actual.sessionStore, clear: vi.fn(), setUser: vi.fn() }
  };
});

vi.mock("@modules/notifications/components/NotificationCenter", () => ({ NotificationCenter: () => <span>Notifications</span> }));
vi.mock("@modules/clinics/components/ClinicModal", () => ({ ClinicModal: ({ mode, onClose, onSaved }: any) => <div>ClinicModal {mode}<button onClick={() => onSaved({ id: "c2", name: "Nueva" })}>Save clinic</button><button onClick={onClose}>Close clinic</button></div> }));
vi.mock("@modules/clinics/components/ClinicOnboardingBanner", () => ({ ClinicOnboardingBanner: ({ onContinue, onDismiss }: any) => <div>Onboarding banner<button onClick={onContinue}>Continue onboarding</button><button onClick={onDismiss}>Dismiss onboarding</button></div> }));
vi.mock("@modules/clinics/screens/ClinicOnboardingScreen", () => ({ ClinicOnboardingScreen: ({ onClose }: any) => <div>Clinic onboarding screen<button onClick={onClose}>Close onboarding</button></div> }));
vi.mock("@shared/layout/ModuleWelcomeScreen", () => ({ ModuleWelcomeScreen: ({ moduleKey, onStart }: any) => <div>Welcome {moduleKey}<button onClick={onStart}>Start module</button></div> }));
vi.mock("@modules/patients/components/PatientModal", () => ({ PatientModal: ({ onClose, onSaved }: any) => <div>Patient modal<button onClick={() => onSaved({ id: "p2", firstName: "Bea", lastNamePaterno: "Lopez" })}>Save patient</button><button onClick={onClose}>Close patient</button></div> }));
vi.mock("@modules/patients/components/PatientsPanel", () => ({ PatientsPanel: () => <div>Patients panel</div> }));
vi.mock("@shared/layout/Sidebar", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/layout/Sidebar")>();
  return { ...actual, Sidebar: ({ setActive, onLogout, setCollapsed }: any) => <nav>
    {(["dashboard", "agenda", "consultorios", "atencion", "pacientes", "expediente", "tratamientos", "caja", "inventario", "contabilidad", "personal", "configuracion"] as const).map((key) => <button key={key} onClick={() => setActive(key)}>{key}</button>)}
    <button onClick={() => setCollapsed(true)}>Collapse</button><button onClick={onLogout}>Logout</button>
  </nav> };
});

vi.mock("@modules/agenda/screens/AgendaScreen", () => ({ AgendaScreen: ({ onStartCare }: any) => <div>Agenda screen<button onClick={() => onStartCare({ id: "p1", firstName: "Ana", lastNamePaterno: "Diaz" })}>Start care</button></div> }));
vi.mock("@modules/cash/screens/CajaScreen", () => ({ CajaScreen: () => <div>Cash screen</div> }));
vi.mock("@modules/dashboard/screens/DashboardScreen", () => ({ DashboardScreen: ({ onCreatePatient, onEditClinic }: any) => <div>Dashboard screen<button onClick={onCreatePatient}>Create patient</button><button onClick={onEditClinic}>Edit clinic</button></div> }));
vi.mock("@modules/records/screens/ExpedienteScreen", () => ({ ExpedienteScreen: () => <div>Record screen</div> }));
vi.mock("@modules/inventory/screens/InventarioScreen", () => ({ InventarioScreen: () => <div>Inventory screen</div> }));
vi.mock("@modules/staff/screens/PersonalScreen", () => ({ PersonalScreen: () => <div>Staff screen</div> }));
vi.mock("@modules/clinics/screens/ConsultoriosScreen", () => ({ ConsultoriosScreen: () => <div>Rooms screen</div> }));
vi.mock("@modules/accounting/screens/ContabilidadScreen", () => ({ ContabilidadScreen: () => <div>Accounting screen</div> }));
vi.mock("@modules/treatments/screens/TratamientosScreen", () => ({ TratamientosScreen: () => <div>Treatments screen</div> }));
vi.mock("@modules/treatments/screens/PatientCareScreen", () => ({ PatientCareScreen: ({ patient, onBack }: any) => <div>Care for {patient.firstName}<button onClick={onBack}>Back from care</button></div> }));
vi.mock("@modules/settings/screens/SettingsScreen", () => ({ SettingsScreen: () => <div>Settings screen</div> }));

const user: UserProfile = {
  id: "u1", email: "ana@example.test", fullName: "Ana García", emailVerified: true,
  themePreference: "SYSTEM", active: true,
  clinics: [{ id: "c1", name: "Clínica Norte", role: "ADMIN", permissions: ["VIEW_DASHBOARD", "VIEW_AGENDA", "VIEW_PATIENTS", "VIEW_MEDICAL_RECORDS", "VIEW_TREATMENTS", "VIEW_CASH", "VIEW_INVENTORY", "VIEW_ACCOUNTING", "VIEW_STAFF", "VIEW_CLINIC_SETTINGS", "VIEW_ROOMS", "VIEW_PATIENT_CARE", "MANAGE_PATIENTS"] }]
};
const clinic = { id: "c1", name: "Clínica Norte", ownerUserId: "u1", specialty: "SIN_CONFIGURAR", email: "", legalName: "", rfc: "", addressStreet: "" };

describe("AppShell navigation and account actions", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    window.history.replaceState({}, "", "/dashboard");
    vi.mocked(api.clinicsApi.list).mockResolvedValue([clinic] as never);
    vi.mocked(api.patientsApi.listByClinic).mockResolvedValue([{ id: "p1", firstName: "Ana", lastNamePaterno: "Diaz" }] as never);
    vi.mocked(api.ticketsApi.listPendingAppointmentCharges).mockResolvedValue([] as never);
    vi.mocked(api.treatmentCatalogApi.list).mockResolvedValue([] as never);
  });
  afterEach(cleanup);

  it("loads clinic context, dismisses onboarding, navigates and persists the sidebar state", async () => {
    const setUser = vi.fn();
    render(<AppShell user={user} setUser={setUser} theme="light" setTheme={vi.fn()} colorPalette="default" setColorPalette={vi.fn()} />);
    expect(await screen.findByText("Dashboard screen")).toBeTruthy();
    expect(api.clinicsApi.list).toHaveBeenCalledOnce();
    expect(api.patientsApi.listByClinic).toHaveBeenCalledWith("c1");
    await userEvent.click(screen.getByRole("button", { name: "Dismiss onboarding" }));
    await userEvent.click(screen.getByRole("button", { name: "agenda" }));
    expect(await screen.findByText("Welcome agenda")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Start module" }));
    expect(await screen.findByText("Agenda screen")).toBeTruthy();
    expect(localStorage.getItem("clinicloud.module-welcome.u1.c1.agenda")).toBe("seen");
    await userEvent.click(screen.getByRole("button", { name: "Collapse" }));
    expect(localStorage.getItem("clinicloud.sidebar")).toBe("collapsed");
  });

  it("creates and edits clinic, launches guided onboarding and opens patient creation", async () => {
    render(<AppShell user={user} setUser={vi.fn()} theme="light" setTheme={vi.fn()} colorPalette="default" setColorPalette={vi.fn()} />);
    expect(await screen.findByText("Dashboard screen")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Edit clinic" }));
    expect(screen.getByText("ClinicModal edit")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Save clinic" }));
    expect(await screen.findByText("Datos de la clínica actualizados.")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Continue onboarding" }));
    expect(screen.getByText("Clinic onboarding screen")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Close onboarding" }));
    await userEvent.click(screen.getByRole("button", { name: "pacientes" }));
    await userEvent.click(await screen.findByRole("button", { name: "Start module" }));
    await waitFor(() => expect(screen.getByText("Patients panel")).toBeTruthy());
    await userEvent.click(screen.getByRole("button", { name: /Nuevo paciente/ }));
    expect(screen.getByText("Patient modal")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Save patient" }));
    expect(await screen.findByText("Paciente registrado correctamente.")).toBeTruthy();
  });

  it("hides the create-patient action when the plan only allows reading", async () => {
    const readOnlyUser: UserProfile = {
      ...user,
      clinics: [{ ...user.clinics[0], permissions: user.clinics[0].permissions!.filter((p) => p.startsWith("VIEW_")) }]
    };
    render(<AppShell user={readOnlyUser} setUser={vi.fn()} theme="light" setTheme={vi.fn()} colorPalette="default" setColorPalette={vi.fn()} />);
    expect(await screen.findByText("Dashboard screen")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "pacientes" }));
    await userEvent.click(await screen.findByRole("button", { name: "Start module" }));
    await waitFor(() => expect(screen.getByText("Patients panel")).toBeTruthy());
    expect(screen.queryByRole("button", { name: /Nuevo paciente/ })).toBeNull();
  });

  it("shows the module views, clinic admin, google calendar callbacks and logs out", async () => {
    window.history.replaceState({}, "", "/dashboard?googleCalendar=connected&other=1");
    const setUser = vi.fn();
    render(<AppShell user={user} setUser={setUser} theme="light" setTheme={vi.fn()} colorPalette="default" setColorPalette={vi.fn()} />);
    expect(await screen.findByText("Settings screen")).toBeTruthy();
    expect(screen.getByText("Google Calendar conectado correctamente.")).toBeTruthy();
    expect(window.location.search).toBe("?other=1");
    for (const [key, label] of [["consultorios", "Rooms screen"], ["expediente", "Record screen"], ["tratamientos", "Treatments screen"], ["caja", "Cash screen"], ["inventario", "Inventory screen"], ["contabilidad", "Accounting screen"], ["personal", "Staff screen"]]) {
      await userEvent.click(screen.getByRole("button", { name: key }));
      if (key !== "consultorios" && key !== "contabilidad") {
        await userEvent.click(await screen.findByRole("button", { name: "Start module" }));
      }
      expect(await screen.findByText(label)).toBeTruthy();
    }
    await userEvent.click(screen.getByRole("button", { name: "agenda" }));
    await userEvent.click(await screen.findByRole("button", { name: "Start module" }));
    await userEvent.click(await screen.findByRole("button", { name: "Start care" }));
    expect(await screen.findByText("Care for Ana")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Back from care" }));
    expect(await screen.findByText("Dashboard screen")).toBeTruthy();
    await userEvent.click(screen.getAllByRole("button", { name: "Logout" })[0]);
    await waitFor(() => expect(setUser).toHaveBeenCalledWith(null));
    expect(api.sessionStore.clear).toHaveBeenCalledOnce();
  });
});
