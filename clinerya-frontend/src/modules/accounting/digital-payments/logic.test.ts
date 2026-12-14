import { describe, expect, it } from "vitest";
import { formatAge, formatCents, buildDigitalPaymentsQuery, isDigitalPaymentError } from "./logic";

describe("digital payments logic", () => {
  it("serializes filters and pagination using the API contract", () => {
    const query = buildDigitalPaymentsQuery({
      statuses: ["UNKNOWN", "ISSUE_FAILED"], from: "2026-12-01", to: "2026-12-13",
      minAmount: "100.25", maxAmount: "", patientId: "p-1", requestId: "req-1", onlyErrors: true, page: 2, size: 20
    });
    expect(query.toString()).toContain("status=UNKNOWN%2CISSUE_FAILED");
    expect(query.get("minAmountCents")).toBe("10025");
    expect(query.get("from")).toBe("2026-12-01T00:00:00Z");
    expect(query.get("to")).toBe("2026-12-14T00:00:00.000Z");
    expect(query.get("patientId")).toBe("p-1");
    expect(query.get("onlyErrors")).toBe("true");
    expect(query.get("page")).toBe("2");
  });

  it("formats cents as Mexican pesos and recognizes error states and codes", () => {
    expect(formatCents(123456)).toContain("1,234.56");
    expect(isDigitalPaymentError({ status: "UNKNOWN", failureReason: null, lastCauseCode: null, lastHttpStatus: null })).toBe(true);
    expect(isDigitalPaymentError({ status: "ISSUED", failureReason: null, lastCauseCode: "PEY_TIMEOUT", lastHttpStatus: null })).toBe(true);
    expect(isDigitalPaymentError({ status: "ISSUED", failureReason: null, lastCauseCode: null, lastHttpStatus: null })).toBe(false);
    expect(formatAge(75)).toBe("1 min");
    expect(formatAge(15)).toBe("15 s");
    expect(formatAge(3660)).toBe("1 h 1 min");
    expect(formatAge(90000)).toContain("1 d");
  });

  it("omits blank filters and ignores invalid amounts", () => {
    const query = buildDigitalPaymentsQuery({
      statuses: [], from: "", to: "", minAmount: "abc", maxAmount: "", patientId: " ", requestId: " ",
      onlyErrors: false, page: 0, size: 20
    });
    expect(query.toString()).toBe("page=0&size=20");
  });
});
