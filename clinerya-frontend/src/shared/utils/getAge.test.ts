import { afterEach, describe, expect, it, vi } from "vitest";
import { getAge } from "./getAge";

describe("getAge", () => {
  afterEach(() => vi.useRealTimers());

  it("returns undefined for absent or invalid dates", () => {
    expect(getAge()).toBeUndefined();
    expect(getAge("")).toBeUndefined();
    expect(getAge("not-a-date")).toBeUndefined();
  });

  it("accounts for whether the birthday has happened yet this year", () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2025-03-14T12:00:00.000Z"));

    expect(getAge("2000-03-14")).toBe(25);
    expect(getAge("2000-03-15")).toBe(24);
    expect(getAge("2000-02-29")).toBe(25);
  });
});
