import { Promo, PromoAmountType, PromoType } from "@/interfaces/PromoTypes";

const MIN_PAID_PRICE_CENTS = 50;

function formatShortDollars(cents: number): string {
  return `$${(cents / 100).toFixed(cents % 100 === 0 ? 0 : 2)}`;
}

function formatShortDate(iso: string): string | null {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return null;
  }
  return date.toLocaleDateString("en-AU", {
    day: "numeric",
    month: "short",
  });
}

export function isPromoAvailableAt(promo: Promo, now: Date = new Date()): boolean {
  if (promo.type !== PromoType.EARLY_BIRD) {
    return true;
  }
  if (!promo.endsAt) {
    return false;
  }
  const endsMs = new Date(promo.endsAt).getTime();
  return !Number.isNaN(endsMs) && now.getTime() < endsMs;
}

export interface EarlyBirdPricePreview {
  discountedUnitPriceCents: number;
  endsAtLabel: string | null;
}

export function getEarlyBirdPricePreview(
  unitPriceCents: number,
  promos: Promo[],
  now: Date = new Date()
): EarlyBirdPricePreview | null {
  if (unitPriceCents <= 0) {
    return null;
  }
  const activeEarlyBirds = promos.filter(
    (promo) => promo.type === PromoType.EARLY_BIRD && promo.amount > 0 && isPromoAvailableAt(promo, now)
  );
  if (activeEarlyBirds.length === 0) {
    return null;
  }

  let running = unitPriceCents;
  let earliestEndsMs = Number.POSITIVE_INFINITY;
  let earliestEndsIso: string | null = null;

  for (const promo of activeEarlyBirds) {
    const discount =
      promo.amountType === PromoAmountType.FLAT
        ? promo.amount
        : Math.round(running * (promo.amount / 100));
    if (discount <= 0) {
      continue;
    }
    running = Math.max(0, running - Math.min(discount, running));
    if (promo.endsAt) {
      const endsMs = new Date(promo.endsAt).getTime();
      if (!Number.isNaN(endsMs) && endsMs < earliestEndsMs) {
        earliestEndsMs = endsMs;
        earliestEndsIso = promo.endsAt;
      }
    }
  }

  const finalPrice =
    running <= 0
      ? 0
      : Math.min(unitPriceCents, Math.max(running, Math.min(unitPriceCents, MIN_PAID_PRICE_CENTS)));

  if (finalPrice >= unitPriceCents) {
    return null;
  }

  return {
    discountedUnitPriceCents: finalPrice,
    endsAtLabel: earliestEndsIso ? formatShortDate(earliestEndsIso) : null,
  };
}

export function formatGroupDealHint(promos: Promo[], quantity: number): string | null {
  const hints: string[] = [];
  for (const promo of promos) {
    if (promo.type !== PromoType.GROUP_DEAL || promo.amount <= 0) {
      continue;
    }
    const groupSize = promo.groupSize ?? 2;
    if (groupSize < 2) {
      continue;
    }
    if (quantity >= groupSize) {
      if (promo.amountType === PromoAmountType.FLAT) {
        const groups = Math.floor(quantity / groupSize);
        hints.push(`Saving ${formatShortDollars(promo.amount * groups)} at checkout`);
      } else {
        hints.push(`${promo.amount}% group discount at checkout`);
      }
    } else {
      const saving =
        promo.amountType === PromoAmountType.PERCENT
          ? `${promo.amount}%`
          : formatShortDollars(promo.amount);
      hints.push(`Buy ${groupSize}, save ${saving}`);
    }
  }
  return hints.length > 0 ? hints.join(" · ") : null;
}

export function formatPromoDiscount(promo: Pick<Promo, "type" | "amountType" | "amount">): string {
  if (promo.amountType === PromoAmountType.PERCENT) {
    return `${promo.amount}% off`;
  }
  const unit = promo.type === PromoType.EARLY_BIRD ? "per ticket" : "per group";
  return `${formatShortDollars(promo.amount)} off ${unit}`;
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
