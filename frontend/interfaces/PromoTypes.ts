import { EventTicketTypeId } from "./EventTicketTypeTypes";
import { EventId } from "./EventTypes";
import { Branded } from "./index";
import { UserId } from "./UserTypes";

export type PromoId = Branded<string, "PromoId">;

export enum PromoType {
  GROUP_DEAL = "GROUP_DEAL",
  EARLY_BIRD = "EARLY_BIRD",
}

export enum PromoAmountType {
  FLAT = "FLAT",
  PERCENT = "PERCENT",
}

export interface Promo {
  promoId: PromoId;
  organiserId: UserId;
  name: string;
  type: PromoType;
  amountType: PromoAmountType;
  /** Cents for FLAT, whole percent (1-100) for PERCENT. */
  amount: number;
  groupSize?: number | null;
  /** RFC 3339 timestamp string for EARLY_BIRD. */
  endsAt?: string | null;
}

export interface PromoRecord {
  promo: Promo;
  isActive: boolean;
  isPrivate: boolean;
}

export interface EventPromo {
  promoId: PromoId;
}

/** Ticket type ID -> ordered list of attached promos. */
export type EventPromosMap = Record<EventTicketTypeId, EventPromo[]>;

export interface PriceQuote {
  unitPriceCents: number;
  quantity: number;
  subtotalCents: number;
  discountCents: number;
  totalCents: number;
  appliedPromoNames: string[];
}

export interface CreatePromoRequest {
  name: string;
  type: PromoType;
  amountType: PromoAmountType;
  amount: number;
  groupSize?: number | null;
  endsAt?: string | null;
  isActive?: boolean;
  isPrivate?: boolean;
}

export interface UpdatePromoRequest extends CreatePromoRequest {
  promoId: PromoId;
}

export interface DeletePromoRequest {
  promoId: PromoId;
}

export interface DeletePromoResponse {
  promoId: PromoId;
}

export interface GetPromosResponse {
  promos: PromoRecord[];
}

export interface GetPriceQuoteRequest {
  eventId: EventId;
  eventTicketTypeId: EventTicketTypeId;
  quantity: number;
}

export function formatPromoDiscount(promo: Pick<Promo, "amountType" | "amount">): string {
  if (promo.amountType === PromoAmountType.PERCENT) {
    return `${promo.amount}% off`;
  }
  const dollars = (promo.amount / 100).toFixed(promo.amount % 100 === 0 ? 0 : 2);
  return `$${dollars} off`;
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
      : endDate.toLocaleDateString("en-AU", { day: "numeric", month: "short", year: "numeric" });
    return `Early bird until ${label} · ${discount}`;
  }
  return `Early bird · ${discount}`;
}
