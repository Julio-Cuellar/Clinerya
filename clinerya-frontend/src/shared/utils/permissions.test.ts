import { describe, expect, it } from "vitest";
import { canWriteModule, hasPermission } from "./permissions";

describe("hasPermission", () => {
  it("does not hide anything while the permissions are still unknown", () => {
    expect(hasPermission(undefined, "MANAGE_AGENDA")).toBe(true);
  });

  it("checks the exact permission name", () => {
    expect(hasPermission(["VIEW_AGENDA", "MANAGE_AGENDA"], "MANAGE_AGENDA")).toBe(true);
    expect(hasPermission(["VIEW_AGENDA"], "MANAGE_AGENDA")).toBe(false);
  });
});

describe("canWriteModule", () => {
  const lapsed = ["VIEW_AGENDA", "VIEW_PATIENTS", "VIEW_CASH", "VIEW_MEDICAL_RECORDS", "EXPORT_PATIENTS"];
  const active = [...lapsed, "MANAGE_AGENDA", "MANAGE_PATIENTS", "MANAGE_CASH"];

  it("allows writing when the module's manage permission is granted", () => {
    expect(canWriteModule(active, "agenda")).toBe(true);
    expect(canWriteModule(active, "pacientes")).toBe(true);
    expect(canWriteModule(active, "caja")).toBe(true);
  });

  it("blocks writing when only view permissions survive, as with a lapsed plan", () => {
    expect(canWriteModule(lapsed, "agenda")).toBe(false);
    expect(canWriteModule(lapsed, "pacientes")).toBe(false);
    expect(canWriteModule(lapsed, "caja")).toBe(false);
  });

  it("keeps unknown permissions permissive so the backend stays the judge", () => {
    expect(canWriteModule(undefined, "agenda")).toBe(true);
  });

  it("treats modules without a write action as always writable", () => {
    expect(canWriteModule(lapsed, "dashboard")).toBe(true);
    expect(canWriteModule(lapsed, "expediente")).toBe(true);
  });
});
