import { describe, expect, it } from "vitest";
import { noPlanIntro, payButtonLabel, planButtonLabel, trialIntro } from "./trialCopy";

describe("trial copy", () => {
  it("promises the 14-day trial only when the clinic is eligible", () => {
    expect(trialIntro(true)).toContain("14 días de prueba");
    expect(planButtonLabel(true, "Pro")).toBe("Empezar prueba de 14 días con Pro");
    expect(payButtonLabel(true)).toBe("Pagar con Stripe (14 días de prueba)");
    expect(noPlanIntro(true)).toContain("prueba de 14 días");
  });

  it("does not mention a trial for a clinic that already had a subscription", () => {
    for (const text of [trialIntro(false), planButtonLabel(false, "Pro"), payButtonLabel(false), noPlanIntro(false)]) {
      expect(text).not.toMatch(/14|prueba/i);
    }
    expect(planButtonLabel(false, "Pro")).toBe("Suscribirme a Pro");
  });

  it("does not promise a trial while it is still unknown", () => {
    for (const text of [trialIntro(null), planButtonLabel(null, "Pro"), payButtonLabel(null), noPlanIntro(null)]) {
      expect(text).not.toMatch(/14|prueba/i);
    }
  });
});
