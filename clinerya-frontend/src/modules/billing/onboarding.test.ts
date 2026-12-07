import { describe, expect, it } from "vitest";
import { resolveOnboardingStage } from "./onboarding";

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

  it("sends the owner back to choose a plan when the subscription lapsed", () => {
    expect(resolveOnboardingStage({ ...owner, hasPlan: true, planStatus: "LAPSED" })).toBe("choose-plan");
  });

  it("keeps working during the grace period", () => {
    expect(resolveOnboardingStage({ ...owner, hasPlan: true, planStatus: "GRACE" })).toBe("app");
  });

  it("never blocks staff who are not the owner: only the owner can pay", () => {
    expect(resolveOnboardingStage({ ...owner, isOwner: false })).toBe("app");
    expect(resolveOnboardingStage({ ...owner, isOwner: false, returnState: "success" })).toBe("app");
  });
});
