import { describe, expect, it } from "vitest";
import { buildAssignPlanRequest } from "./assignPlan";

const GIB = 1024 ** 3;

describe("buildAssignPlanRequest", () => {
  it("builds the backend payload converting extra storage from GB to bytes", () => {
    expect(
      buildAssignPlanRequest({ planCode: "PRO", status: "ACTIVE", extraUsers: 2, extraStorageGib: 20, reason: " prueba " })
    ).toEqual({
      ok: true,
      request: { planCode: "PRO", status: "ACTIVE", extraUsers: 2, extraStorageBytes: 20 * GIB, reason: "prueba" }
    });
  });

  it("defaults the reason to a manual-test note when empty", () => {
    const result = buildAssignPlanRequest({ planCode: "PLUS", status: "ACTIVE", extraUsers: 0, extraStorageGib: 0, reason: "  " });
    expect(result.ok && result.request.reason).toBe("Prueba manual de plan");
  });

  it("rejects negative or fractional extras", () => {
    expect(buildAssignPlanRequest({ planCode: "MAX", status: "ACTIVE", extraUsers: -1, extraStorageGib: 0, reason: "" }))
      .toEqual({ ok: false, error: "Los usuarios extra deben ser un entero mayor o igual a 0." });
    expect(buildAssignPlanRequest({ planCode: "MAX", status: "ACTIVE", extraUsers: 1.5, extraStorageGib: 0, reason: "" }).ok)
      .toBe(false);
    expect(buildAssignPlanRequest({ planCode: "MAX", status: "ACTIVE", extraUsers: 0, extraStorageGib: -5, reason: "" }))
      .toEqual({ ok: false, error: "El almacenamiento extra debe ser mayor o igual a 0." });
  });
});
