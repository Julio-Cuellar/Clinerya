import { describe, expect, it } from "vitest";
import {
  LOWER_ARCH,
  SURFACE_LABELS,
  UPPER_ARCH,
  calculateCpodIndex,
  emptyTooth,
  parseOdontogram,
  serializeOdontogram
} from "./odontogram";

describe("odontogram serialization", () => {
  it("creates an empty tooth and handles empty or malformed data", () => {
    expect(emptyTooth()).toEqual({ surfaces: {}, whole: "sano" });
    expect(parseOdontogram(undefined)).toEqual({ teeth: {} });
    expect(parseOdontogram("not json")).toEqual({ teeth: {} });
    expect(parseOdontogram(JSON.stringify({ teeth: { "11": emptyTooth() } }))).toEqual({
      teeth: { "11": emptyTooth() }
    });
  });

  it("round-trips an odontogram and contains both permanent arches", () => {
    const value = { teeth: { "11": { surfaces: { V: "caries" as const }, whole: "sano" as const } } };
    expect(parseOdontogram(serializeOdontogram(value))).toEqual(value);
    expect(UPPER_ARCH).toHaveLength(16);
    expect(LOWER_ARCH).toHaveLength(16);
    expect(SURFACE_LABELS.V).toBe("Vestibular");
  });
});

describe("calculateCpodIndex", () => {
  it("counts permanent teeth once using missing, decay, then filling precedence", () => {
    const raw = JSON.stringify({
      teeth: {
        "11": { surfaces: { V: "caries", O: "obturado" }, whole: "sano" },
        "12": { surfaces: { V: "caries" }, whole: "ausente" },
        "13": { surfaces: {}, whole: "corona" },
        "51": { surfaces: { V: "caries" }, whole: "sano" }
      }
    });
    expect(calculateCpodIndex(raw)).toEqual({ decayed: 1, missing: 1, filled: 1, total: 3 });
  });

  it("counts secondary caries and obturations", () => {
    expect(calculateCpodIndex(JSON.stringify({
      teeth: {
        "21": { surfaces: { D: "caries_secundaria" }, whole: "sano" },
        "22": { surfaces: { O: "obturado" }, whole: "sano" }
      }
    }))).toEqual({ decayed: 1, missing: 0, filled: 1, total: 2 });
  });
});
