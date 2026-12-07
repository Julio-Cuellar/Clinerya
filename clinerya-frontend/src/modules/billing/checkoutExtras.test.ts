import { describe, expect, it } from "vitest";
import { checkoutStorageFor, storageOptionLabel } from "./checkoutExtras";
import type { PlanCatalogItem, StoragePackage } from "./types";

const packages: StoragePackage[] = [
  { gib: 20, monthlyMxn: 25 },
  { gib: 50, monthlyMxn: 55 }
];

function plan(code: string, includedStorageBytes: number | null): PlanCatalogItem {
  return {
    code,
    name: code,
    monthlyPriceMxn: 0,
    includedUsers: 1,
    maxRooms: 1,
    includedStorageBytes,
    permissionCount: 0,
    modules: []
  } as PlanCatalogItem;
}

describe("checkoutStorageFor", () => {
  it("sends the chosen package for a plan with limited storage", () => {
    expect(checkoutStorageFor(plan("PRO", 20 * 1024 ** 3), 50, packages)).toBe(50);
  });

  it("sends nothing when no package was chosen", () => {
    expect(checkoutStorageFor(plan("PRO", 20 * 1024 ** 3), 0, packages)).toBe(0);
  });

  it("drops the package for a plan with unlimited storage", () => {
    expect(checkoutStorageFor(plan("MAX", null), 50, packages)).toBe(0);
  });

  it("drops a package that is not in the catalog", () => {
    expect(checkoutStorageFor(plan("PLUS", 10 * 1024 ** 3), 33, packages)).toBe(0);
  });

  it("sends nothing while the plan or the catalog is not loaded", () => {
    expect(checkoutStorageFor(undefined, 50, packages)).toBe(0);
    expect(checkoutStorageFor(plan("PLUS", 10 * 1024 ** 3), 50, [])).toBe(0);
  });
});

describe("storageOptionLabel", () => {
  it("shows the size and the monthly price without VAT", () => {
    expect(storageOptionLabel({ gib: 50, monthlyMxn: 55 })).toBe("50 GB · $55 al mes");
  });
});
