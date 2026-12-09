import { Promo, PromoAmountType, PromoType } from "@/interfaces/PromoTypes";

export function formatPromoDiscount(promo: Pick<Promo, "type" | "amountType" | "amount">): string {
  if (promo.amountType === PromoAmountType.PERCENT) {
    return `${promo.amount}% off`;
  }
  const dollars = (promo.amount / 100).toFixed(promo.amount % 100 === 0 ? 0 : 2);
  const unit = promo.type === PromoType.EARLY_BIRD ? "per ticket" : "per group";
  return `$${dollars} off ${unit}`;
}

export function formatPromoSummary(promo: Promo): string {
  const discount = formatPromoDiscount(promo);
  if (promo.type === PromoType.GROUP_DEAL) {
    return `Every ${promo.groupSize ?? 2} tickets · ${discount}`;
  }
  if (promo.endsAt) {
    const endDate = new Date(promo.endsAt);
    const label = Number.isNaN(endDate.getTime())
      ? promo.endsAt
      : endDate.toLocaleString("en-AU", {
          day: "numeric",
          month: "short",
          year: "numeric",
          hour: "numeric",
          minute: "2-digit",
        });
    return `Early bird until ${label} · ${discount}`;
  }
  return `Early bird · ${discount}`;
}
