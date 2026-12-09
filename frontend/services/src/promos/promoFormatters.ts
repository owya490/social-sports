import { Promo, PromoAmountType, PromoType } from "@/interfaces/PromoTypes";

function formatShortDollars(cents: number): string {
  return `$${(cents / 100).toFixed(cents % 100 === 0 ? 0 : 2)}`;
}

export function formatPromoDiscount(promo: Pick<Promo, "type" | "amountType" | "amount">): string {
  if (promo.amountType === PromoAmountType.PERCENT) {
    return `${promo.amount}% off`;
  }
  const unit = promo.type === PromoType.EARLY_BIRD ? "per ticket" : "per group";
  return `${formatShortDollars(promo.amount)} off ${unit}`;
}

export function formatPromoBadgeLabel(promo: Promo): string {
  const saving =
    promo.amountType === PromoAmountType.PERCENT
      ? `${promo.amount}%`
      : formatShortDollars(promo.amount);
  if (promo.type === PromoType.GROUP_DEAL) {
    return `Buy ${promo.groupSize ?? 2}, save ${saving}`;
  }
  if (promo.endsAt) {
    const endDate = new Date(promo.endsAt);
    if (!Number.isNaN(endDate.getTime())) {
      const shortDate = endDate.toLocaleDateString("en-AU", {
        day: "numeric",
        month: "short",
      });
      return `${saving} off until ${shortDate}`;
    }
  }
  return `Early bird · ${saving} off`;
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
