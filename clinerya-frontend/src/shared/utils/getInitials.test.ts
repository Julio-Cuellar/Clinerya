import { describe, expect, it } from "vitest";
import { getInitials } from "./getInitials";

describe("getInitials", () => {
  it("uses up to two non-empty name parts and uppercases them", () => {
    expect(getInitials("  ana   pérez lopez ")).toBe("AP");
    expect(getInitials("maría")).toBe("M");
  });

  it("uses the generic initials when the name has no parts", () => {
    expect(getInitials("   ")).toBe("MC");
  });
});
