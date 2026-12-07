import { describe, expect, it } from "vitest";
import { readOnlyNotice, resolveOnboardingStage } from "./onboarding";

const owner = { isOwner: true, hasPlan: false, planStatus: null, returnState: null, setupPending: false, paymentAcknowledged: false } as const;

describe("resolveOnboardingStage", () => {
  it("shows the plans first when the owner's clinic has no plan yet", () => {
    expect(resolveOnboardingStage({ ...owner })).toBe("choose-plan");
  });

  it("keeps the owner on the plans even when a clinic setup is pending: pay first, configure after", () => {
    expect(resolveOnboardingStage({ ...owner, setupPending: true })).toBe("choose-plan");
  });

  it("waits for the webhook after Stripe sends the owner back, never trusting the URL alone", () => {
    expect(resolveOnboardingStage({ ...owner, returnState: "success" })).toBe("confirming");
  });

  it("celebrates the payment once the plan is really active and the owner has not continued", () => {
    expect(resolveOnboardingStage({ ...owner, hasPlan: true, planStatus: "ACTIVE", returnState: "success" })).toBe("payment-success");
  });

  it("moves on to the clinic setup after the owner continues from the payment screen", () => {
    expect(
      resolveOnboardingStage({ ...owner, hasPlan: true, planStatus: "ACTIVE", returnState: "success", paymentAcknowledged: true, setupPending: true })
    ).toBe("clinic-setup");
  });

  it("goes straight to the app when the plan is active and nothing is pending", () => {
    expect(resolveOnboardingStage({ ...owner, hasPlan: true, planStatus: "ACTIVE" })).toBe("app");
  });

  it("asks for the clinic setup on reload if it was still pending", () => {
    expect(resolveOnboardingStage({ ...owner, hasPlan: true, planStatus: "ACTIVE", setupPending: true })).toBe("clinic-setup");
  });

  it("keeps a lapsed clinic in the app in read-only mode instead of locking the owner out", () => {
    expect(resolveOnboardingStage({ ...owner, hasPlan: true, planStatus: "LAPSED" })).toBe("app");
  });

  it("still shows the payment confirmation when a lapsed owner pays again", () => {
    expect(resolveOnboardingStage({ ...owner, hasPlan: true, planStatus: "LAPSED", returnState: "success" })).toBe("confirming");
  });

  it("keeps working during the grace period", () => {
    expect(resolveOnboardingStage({ ...owner, hasPlan: true, planStatus: "GRACE" })).toBe("app");
  });

  it("never blocks staff who are not the owner: only the owner can pay", () => {
    expect(resolveOnboardingStage({ ...owner, isOwner: false })).toBe("app");
    expect(resolveOnboardingStage({ ...owner, isOwner: false, returnState: "success" })).toBe("app");
  });
});

describe("readOnlyNotice", () => {
  it("tells the owner the clinic is read-only and lets them reactivate", () => {
    const notice = readOnlyNotice({ isOwner: true, hasPlan: true, planStatus: "LAPSED" });
    expect(notice?.canReactivate).toBe(true);
    expect(notice?.message).toMatch(/solo lectura/i);
  });

  it("tells staff to ask the owner, without a reactivate button", () => {
    const notice = readOnlyNotice({ isOwner: false, hasPlan: true, planStatus: "LAPSED" });
    expect(notice?.canReactivate).toBe(false);
    expect(notice?.message).toMatch(/titular/i);
  });

  it("shows nothing while the plan is active or in grace", () => {
    expect(readOnlyNotice({ isOwner: true, hasPlan: true, planStatus: "ACTIVE" })).toBeNull();
    expect(readOnlyNotice({ isOwner: true, hasPlan: true, planStatus: "GRACE" })).toBeNull();
    expect(readOnlyNotice({ isOwner: true, hasPlan: false, planStatus: null })).toBeNull();
  });
});
