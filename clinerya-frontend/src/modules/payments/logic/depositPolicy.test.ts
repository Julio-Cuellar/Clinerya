import { describe, expect, it } from "vitest";
import { basisPointsToPercent, centsToFixedAmount, fixedAmountToCents, percentToBasisPoints, percentExample, validateDepositDraft } from "./depositPolicy";

describe("deposit policy conversions", () => {
  it("converts pesos and percentages to integers without floating point", () => {
    expect(fixedAmountToCents("150.50")).toBe(15050);
    expect(percentToBasisPoints("12.5")).toBe(1250);
    expect(centsToFixedAmount(15050)).toBe("150.50");
    expect(basisPointsToPercent(1250)).toBe("12.50");
  });
  it("rejects excessive decimals and values outside API limits", () => {
    expect(fixedAmountToCents("1.001")).toBeNull();
    expect(percentToBasisPoints("100.01")).toBe(10001);
    expect(validateDepositDraft({ enabled: true, mode: "PERCENT", value: "100.01", qrMinutes: "15" },
      { maxFixedAmountCents: 500000, minQrTtlSeconds: 360, maxQrTtlSeconds: 1800 })).toMatchObject({ error: expect.any(String) });
    expect(validateDepositDraft({ enabled: true, mode: "FIXED", value: "6000", qrMinutes: "6" },
      { maxFixedAmountCents: 500000, minQrTtlSeconds: 360, maxQrTtlSeconds: 1800 })).toMatchObject({ error: expect.any(String) });
  });
  it("explains the percentage base and rounds the displayed example half up", () => {
    expect(percentExample(3000, 80000)).toBe("30.00 % de $800.00 = $240.00");
    expect(percentExample(5000, 3)).toBe("50.00 % de $0.03 = $0.02");
    expect(percentExample(null, 80000)).toBeNull();
  });
});
