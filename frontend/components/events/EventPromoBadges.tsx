"use client";

import { Promo, PromoType } from "@/interfaces/PromoTypes";
import { formatPromoBadgeLabel } from "@/services/src/promos/promoFormatters";
import { TagIcon } from "@heroicons/react/24/outline";

interface EventPromoBadgesProps {
  promos: Promo[];
  className?: string;
  now?: Date;
}

function isPromoAvailable(promo: Promo, nowMs: number): boolean {
  if (promo.type !== PromoType.EARLY_BIRD) {
    return true;
  }
  if (!promo.endsAt) {
    return false;
  }
  const endsMs = new Date(promo.endsAt).getTime();
  return !Number.isNaN(endsMs) && nowMs < endsMs;
}

export function EventPromoBadges({ promos, className = "", now }: EventPromoBadgesProps) {
  const nowMs = (now ?? new Date()).getTime();
  const visible = promos.filter((promo) => isPromoAvailable(promo, nowMs));

  if (visible.length === 0) {
    return null;
  }

  return (
    <ul className={`flex flex-wrap gap-1.5 ${className}`} aria-label="Available deals">
      {visible.map((promo) => (
        <li
          key={promo.promoId}
          title={promo.name}
          className="inline-flex items-center gap-1 rounded-full border border-border bg-surface px-2.5 py-0.5 text-xs font-medium text-foreground font-sans leading-5"
        >
          <TagIcon className="h-3 w-3 shrink-0 text-foreground-secondary" aria-hidden />
          <span>{formatPromoBadgeLabel(promo)}</span>
        </li>
      ))}
    </ul>
  );
}
