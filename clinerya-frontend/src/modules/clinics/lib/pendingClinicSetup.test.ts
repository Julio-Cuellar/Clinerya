import { beforeEach, describe, expect, it, vi } from "vitest";
import { clearPendingClinicSetup, isClinicSetupPending, markClinicSetupPending } from "./pendingClinicSetup";

describe("pendingClinicSetup", () => {
  beforeEach(() => {
    const store = new Map<string, string>();
    vi.stubGlobal("localStorage", {
      getItem: (key: string) => store.get(key) ?? null,
      setItem: (key: string, value: string) => void store.set(key, value),
      removeItem: (key: string) => void store.delete(key)
    });
  });

  it("survives a reload, so leaving to pay on Stripe does not skip the clinic setup", () => {
    markClinicSetupPending("user-1");
    expect(isClinicSetupPending("user-1")).toBe(true);
  });

  it("is per user", () => {
    markClinicSetupPending("user-1");
    expect(isClinicSetupPending("user-2")).toBe(false);
  });

  it("is cleared once the clinic data is saved", () => {
    markClinicSetupPending("user-1");
    clearPendingClinicSetup("user-1");
    expect(isClinicSetupPending("user-1")).toBe(false);
  });
});
