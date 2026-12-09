import { Promo, PromoAmountType, PromoId, PromoType } from "@/interfaces/PromoTypes";
import { UserId } from "@/interfaces/UserTypes";
import { renderToStaticMarkup } from "react-dom/server";
import { EventPromoBadges } from "./EventPromoBadges";

function makePromo(overrides: Partial<Promo>): Promo {
  return {
    promoId: "promo-1" as PromoId,
    organiserId: "org-1" as UserId,
    name: "Bring a friend",
    type: PromoType.GROUP_DEAL,
    amountType: PromoAmountType.FLAT,
    amount: 500,
    groupSize: 2,
    endsAt: null,
    ...overrides,
  };
}

describe("EventPromoBadges", () => {
  const now = new Date("2026-12-10T00:00:00.000Z");

  it("renders nothing when no promos are available", () => {
    expect(renderToStaticMarkup(<EventPromoBadges promos={[]} now={now} />)).toBe("");

    const expired = makePromo({
      promoId: "eb-expired" as PromoId,
      name: "Expired",
      type: PromoType.EARLY_BIRD,
      amountType: PromoAmountType.PERCENT,
      amount: 10,
      endsAt: "2026-12-09T23:59:00.000Z",
    });
    expect(renderToStaticMarkup(<EventPromoBadges promos={[expired]} now={now} />)).toBe("");
  });

  it("renders compact badges for active group deals and early bird promos", () => {
    const groupDeal = makePromo({
      promoId: "gd-1" as PromoId,
      name: "Bring a friend",
      type: PromoType.GROUP_DEAL,
      amountType: PromoAmountType.FLAT,
      amount: 500,
      groupSize: 2,
    });
    const earlyBird = makePromo({
      promoId: "eb-1" as PromoId,
      name: "Early bird",
      type: PromoType.EARLY_BIRD,
      amountType: PromoAmountType.PERCENT,
      amount: 20,
      endsAt: "2026-12-15T12:00:00.000Z",
    });

    const markup = renderToStaticMarkup(<EventPromoBadges promos={[groupDeal, earlyBird]} now={now} />);
    expect(markup).toContain("Buy 2, save $5");
    expect(markup).toContain("20% off until");
    expect(markup).toContain('title="Bring a friend"');
    expect(markup).toContain('title="Early bird"');
  });
});
