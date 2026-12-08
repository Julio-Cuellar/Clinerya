import { describe, expect, it } from "vitest";
import { canCheckout, planPhase, statusLabel, statusTone } from "./planView";

const plan = (status: string | null, hasPlan = true) => ({ hasPlan, status });

describe("planPhase", () => {
  it("is none without a plan or while it is not loaded", () => {
    expect(planPhase(null)).toBe("none");
    expect(planPhase(plan(null, false))).toBe("none");
  });

  it("maps each plan status to its phase", () => {
    expect(planPhase(plan("ACTIVE"))).toBe("active");
    expect(planPhase(plan("GRACE"))).toBe("grace");
    expect(planPhase(plan("LAPSED"))).toBe("lapsed");
  });

  it("treats an unknown status of an existing plan as active", () => {
    expect(planPhase(plan("SOMETHING_NEW"))).toBe("active");
  });
});

describe("canCheckout", () => {
  it("only offers a new checkout when there is no live subscription", () => {
    expect(canCheckout("none")).toBe(true);
    expect(canCheckout("lapsed")).toBe(true);
    expect(canCheckout("active")).toBe(false);
    expect(canCheckout("grace")).toBe(false);
  });
});

describe("status badge", () => {
  it("labels every phase in Spanish", () => {
    expect(statusLabel("active")).toBe("Activo");
    expect(statusLabel("grace")).toBe("Pago pendiente");
    expect(statusLabel("lapsed")).toBe("Vencido");
    expect(statusLabel("none")).toBe("Sin plan");
  });

  it("uses a tone that matches the severity", () => {
    expect(statusTone("active")).toBe("success");
    expect(statusTone("grace")).toBe("warning");
    expect(statusTone("lapsed")).toBe("danger");
    expect(statusTone("none")).toBe("neutral");
  });
});
