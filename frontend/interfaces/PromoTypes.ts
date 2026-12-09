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

export type EventResolvedPromosMap = Partial<Record<EventTicketTypeId, Promo[]>>;

export interface GetPromosForEventRequest {
  eventId: EventId;
}

export interface GetPromosForEventResponse {
  promosByTicketType: EventResolvedPromosMap;
}

export interface GetPriceQuoteRequest {
  eventId: EventId;
  eventTicketTypeId: EventTicketTypeId;
  quantity: number;
}
