import { Promo, PromoAmountType, PromoId, PromoType } from "@/interfaces/PromoTypes";
import { UserId } from "@/interfaces/UserTypes";
import {
  formatGroupDealHint,
  formatPromoDiscount,
  formatPromoSummary,
  getEarlyBirdPricePreview,
} from "../src/promos/promoFormatters";

function makePromo(overrides: Partial<Promo>): Promo {
  return {
    promoId: "promo-1" as PromoId,
    organiserId: "org-1" as UserId,
    name: "Deal",
    type: PromoType.GROUP_DEAL,
    amountType: PromoAmountType.FLAT,
    amount: 500,
    groupSize: 2,
    endsAt: null,
    ...overrides,
  };
}

describe("promoFormatters", () => {
  it("formats flat discount units by promo type", () => {
    expect(
      formatPromoDiscount(makePromo({ type: PromoType.GROUP_DEAL, amountType: PromoAmountType.FLAT, amount: 500 }))
    ).toBe("$5 off per group");
    expect(
      formatPromoDiscount(makePromo({ type: PromoType.EARLY_BIRD, amountType: PromoAmountType.FLAT, amount: 250 }))
    ).toBe("$2.50 off per ticket");
    expect(
      formatPromoDiscount(makePromo({ type: PromoType.EARLY_BIRD, amountType: PromoAmountType.PERCENT, amount: 20 }))
    ).toBe("20% off");
  });

  it("computes inline early bird price preview and skips expired promos", () => {
    const now = new Date("2026-12-10T00:00:00.000Z");
    const activeEarlyBird = makePromo({
      type: PromoType.EARLY_BIRD,
      amountType: PromoAmountType.PERCENT,
      amount: 20,
      endsAt: "2026-12-15T12:00:00.000Z",
    });
    const expiredEarlyBird = makePromo({
      promoId: "promo-expired" as PromoId,
      type: PromoType.EARLY_BIRD,
      amountType: PromoAmountType.FLAT,
      amount: 500,
      endsAt: "2026-12-09T23:59:00.000Z",
    });

    const preview = getEarlyBirdPricePreview(2000, [expiredEarlyBird, activeEarlyBird], now);
    expect(preview?.discountedUnitPriceCents).toBe(1600);
    expect(preview?.endsAtLabel).toMatch(/^\d{1,2} [A-Za-z]{3}$/);

    expect(getEarlyBirdPricePreview(2000, [expiredEarlyBird], now)).toBeNull();
    expect(getEarlyBirdPricePreview(0, [activeEarlyBird], now)).toBeNull();

    const freeEarlyBird = makePromo({
      type: PromoType.EARLY_BIRD,
      amountType: PromoAmountType.PERCENT,
      amount: 100,
      endsAt: "2026-12-15T12:00:00.000Z",
    });
    expect(getEarlyBirdPricePreview(2000, [freeEarlyBird], now)?.discountedUnitPriceCents).toBe(0);
  });

  it("formats group deal hints before and after reaching threshold", () => {
    const flatGroup = makePromo({
      type: PromoType.GROUP_DEAL,
      amountType: PromoAmountType.FLAT,
      amount: 500,
      groupSize: 2,
    });
    const percentGroup = makePromo({
      promoId: "promo-2" as PromoId,
      type: PromoType.GROUP_DEAL,
      amountType: PromoAmountType.PERCENT,
      amount: 15,
      groupSize: 4,
    });

    expect(formatGroupDealHint([flatGroup], 1)).toBe("Buy 2, save $5");
    expect(formatGroupDealHint([flatGroup], 2)).toBe("Saving $5 at checkout");
    expect(formatGroupDealHint([flatGroup], 4)).toBe("Saving $10 at checkout");
    expect(formatGroupDealHint([percentGroup], 2)).toBe("Buy 4, save 15%");
    expect(formatGroupDealHint([percentGroup], 4)).toBe("15% group discount at checkout");
    expect(formatGroupDealHint([], 1)).toBeNull();
  });

  it("formats group deal and early bird summaries with date and time", () => {
    expect(formatPromoSummary(makePromo({ type: PromoType.GROUP_DEAL, groupSize: 4, amount: 1000 }))).toBe(
      "Every 4 tickets · $10 off per group"
    );

    const earlyBird = formatPromoSummary(
      makePromo({
        type: PromoType.EARLY_BIRD,
        amountType: PromoAmountType.FLAT,
        amount: 500,
        endsAt: "2026-12-20T09:30:00.000Z",
      })
    );
    expect(earlyBird).toContain("Early bird until ");
    expect(earlyBird).toMatch(/:\d{2}/);
    expect(earlyBird).toContain("$5 off per ticket");
  });
});
