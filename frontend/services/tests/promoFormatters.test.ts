import { Promo, PromoAmountType, PromoId, PromoType } from "@/interfaces/PromoTypes";
import { UserId } from "@/interfaces/UserTypes";
import { formatPromoBadgeLabel, formatPromoDiscount, formatPromoSummary } from "../src/promos/promoFormatters";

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

  it("formats compact buyer badge labels", () => {
    expect(
      formatPromoBadgeLabel(makePromo({ type: PromoType.GROUP_DEAL, amountType: PromoAmountType.FLAT, amount: 500, groupSize: 2 }))
    ).toBe("Buy 2, save $5");
    expect(
      formatPromoBadgeLabel(makePromo({ type: PromoType.GROUP_DEAL, amountType: PromoAmountType.PERCENT, amount: 15, groupSize: 4 }))
    ).toBe("Buy 4, save 15%");

    const earlyBird = formatPromoBadgeLabel(
      makePromo({
        type: PromoType.EARLY_BIRD,
        amountType: PromoAmountType.PERCENT,
        amount: 20,
        endsAt: "2026-12-20T09:30:00.000Z",
      })
    );
    expect(earlyBird).toMatch(/^20% off until \d{1,2} [A-Za-z]{3}$/);

    expect(
      formatPromoBadgeLabel(makePromo({ type: PromoType.EARLY_BIRD, amountType: PromoAmountType.FLAT, amount: 300, endsAt: null }))
    ).toBe("Early bird · $3 off");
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
