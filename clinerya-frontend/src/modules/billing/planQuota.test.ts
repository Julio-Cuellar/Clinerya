import { describe, expect, it } from "vitest";
import { formatStorage, quotaLevel, quotaPercent, quotaWarnings } from "./planQuota";
import type { PlanUsage } from "./types";

const GIB = 1024 ** 3;

const usage = (overrides: Partial<PlanUsage> = {}): PlanUsage => ({
  hasPlan: true,
  collaborators: 1,
  userLimit: 5,
  activeRooms: 1,
  roomLimit: 3,
  storageBytes: GIB,
  storageLimitBytes: 20 * GIB,
  ...overrides
});

describe("quotaPercent", () => {
  it("returns null when there is no limit", () => {
    expect(quotaPercent(10, null)).toBeNull();
  });

  it("caps at 100 and rounds", () => {
    expect(quotaPercent(1, 3)).toBe(33);
    expect(quotaPercent(9, 3)).toBe(100);
  });

  it("treats a zero limit as full", () => {
    expect(quotaPercent(0, 0)).toBe(100);
  });
});

describe("quotaLevel", () => {
  it("is ok under 80%, warning from 80% and exceeded at the limit", () => {
    expect(quotaLevel(7, 10)).toBe("ok");
    expect(quotaLevel(8, 10)).toBe("warning");
    expect(quotaLevel(10, 10)).toBe("exceeded");
    expect(quotaLevel(12, 10)).toBe("exceeded");
  });

  it("is ok for unlimited quotas", () => {
    expect(quotaLevel(999, null)).toBe("ok");
  });
});

describe("quotaWarnings", () => {
  it("is empty when everything is comfortably under the limits", () => {
    expect(quotaWarnings(usage())).toEqual([]);
  });

  it("lists every quota near or over its limit", () => {
    const warnings = quotaWarnings(usage({ collaborators: 5, activeRooms: 3, storageBytes: 17 * GIB }));
    expect(warnings.map((warning) => warning.type)).toEqual(["USERS", "ROOMS", "STORAGE"]);
    expect(warnings[0].level).toBe("exceeded");
    expect(warnings[2].level).toBe("warning");
  });

  it("returns nothing when the clinic has no plan", () => {
    expect(quotaWarnings(usage({ hasPlan: false }))).toEqual([]);
  });
});

describe("formatStorage", () => {
  it("formats bytes into readable units", () => {
    expect(formatStorage(0)).toBe("0 MB");
    expect(formatStorage(512 * 1024 * 1024)).toBe("512 MB");
    expect(formatStorage(10 * GIB)).toBe("10 GB");
    expect(formatStorage(1.5 * GIB)).toBe("1.5 GB");
  });
});
