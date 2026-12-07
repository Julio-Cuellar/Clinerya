import { describe, expect, it } from "vitest";
import { billingReturnState, newIdempotencyKey } from "./billingReturn";

describe("billingReturnState", () => {
  it("reads the state Stripe Checkout sends back in the URL", () => {
    expect(billingReturnState("?billing=success&session_id=cs_test_1")).toBe("success");
    expect(billingReturnState("?billing=cancelled")).toBe("cancelled");
  });

  it("ignores anything else so a forged URL never shows a paid state", () => {
    expect(billingReturnState("")).toBeNull();
    expect(billingReturnState("?billing=paid")).toBeNull();
    expect(billingReturnState("?other=success")).toBeNull();
  });
});

describe("newIdempotencyKey", () => {
  it("generates a different non-empty key per attempt", () => {
    const first = newIdempotencyKey();
    const second = newIdempotencyKey();
    expect(first.length).toBeGreaterThan(10);
    expect(first).not.toBe(second);
  });
});
