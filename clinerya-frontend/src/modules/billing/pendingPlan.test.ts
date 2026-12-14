import { beforeEach, describe, expect, it, vi } from "vitest";
import { claimPendingPlan, clearPendingPlan, parsePlanParam, pendingPlanFor, rememberPendingPlan } from "./pendingPlan";

describe("parsePlanParam", () => {
  it("reads a valid plan from the registration link", () => {
    expect(parsePlanParam("?register=true&plan=PRO")).toBe("PRO");
    expect(parsePlanParam("?plan=PLUS")).toBe("PLUS");
    expect(parsePlanParam("?plan=MAX&register=true")).toBe("MAX");
  });

  it("accepts any letter case", () => {
    expect(parsePlanParam("?plan=pro")).toBe("PRO");
  });

  it("ignores an unknown plan, so a forged link never picks a price", () => {
    expect(parsePlanParam("?plan=GOLD")).toBeNull();
    expect(parsePlanParam("?plan=")).toBeNull();
    expect(parsePlanParam("?plan=PRO%20MAX")).toBeNull();
  });

  it("returns null when there is no plan", () => {
    expect(parsePlanParam("")).toBeNull();
    expect(parsePlanParam("?register=true")).toBeNull();
  });
});

describe("pending plan across registration and email verification", () => {
  beforeEach(() => {
    const store = new Map<string, string>();
    vi.stubGlobal("localStorage", {
      getItem: (key: string) => store.get(key) ?? null,
      setItem: (key: string, value: string) => void store.set(key, value),
      removeItem: (key: string) => void store.delete(key)
    });
  });

  it("is claimed by the user who verifies the email and survives a reload", () => {
    rememberPendingPlan("PRO");
    claimPendingPlan("user-1");
    expect(pendingPlanFor("user-1")).toBe("PRO");
  });

  it("is not given to another user", () => {
    rememberPendingPlan("PRO");
    claimPendingPlan("user-1");
    expect(pendingPlanFor("user-2")).toBeNull();
  });

  it("can be claimed only once, so the next registration does not inherit it", () => {
    rememberPendingPlan("PRO");
    claimPendingPlan("user-1");
    claimPendingPlan("user-2");
    expect(pendingPlanFor("user-2")).toBeNull();
  });

  it("keeps nothing when the link had no valid plan", () => {
    rememberPendingPlan(null);
    claimPendingPlan("user-1");
    expect(pendingPlanFor("user-1")).toBeNull();
  });

  it("is cleared once checkout starts, so cancelling in Stripe goes back to the plan choice", () => {
    rememberPendingPlan("MAX");
    claimPendingPlan("user-1");
    clearPendingPlan("user-1");
    expect(pendingPlanFor("user-1")).toBeNull();
  });

  it("drops a stored value that is not a valid plan", () => {
    localStorage.setItem("clinicloud.pending-plan.user-1", "GOLD");
    expect(pendingPlanFor("user-1")).toBeNull();
  });
});
