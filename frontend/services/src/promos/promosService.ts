import { EventId } from "@/interfaces/EventTypes";
import { EndpointType } from "@/interfaces/FunctionsTypes";
import {
  CreatePromoRequest,
  DeletePromoRequest,
  DeletePromoResponse,
  EventResolvedPromosMap,
  GetPriceQuoteRequest,
  GetPromosForEventRequest,
  GetPromosForEventResponse,
  GetPromosResponse,
  PriceQuote,
  PromoId,
  PromoRecord,
  UpdatePromoRequest,
} from "@/interfaces/PromoTypes";
import { executeGlobalAppControllerFunction } from "@/services/src/functions/functionsUtils";

export async function getPromos(): Promise<PromoRecord[]> {
  const response = await executeGlobalAppControllerFunction<Record<string, never>, GetPromosResponse>(
    EndpointType.GET_PROMOS,
    {},
    { attachAuth: true }
  );
  return response.promos ?? [];
}

export async function getPromosForEvent(eventId: EventId): Promise<EventResolvedPromosMap> {
  const response = await executeGlobalAppControllerFunction<GetPromosForEventRequest, GetPromosForEventResponse>(
    EndpointType.GET_PROMOS_FOR_EVENT,
    { eventId }
  );
  return response.promosByTicketType ?? {};
}

export function createPromo(request: CreatePromoRequest): Promise<PromoRecord> {
  return executeGlobalAppControllerFunction<CreatePromoRequest, PromoRecord>(
    EndpointType.CREATE_PROMO,
    request,
    { attachAuth: true }
  );
}

export function updatePromo(request: UpdatePromoRequest): Promise<PromoRecord> {
  return executeGlobalAppControllerFunction<UpdatePromoRequest, PromoRecord>(
    EndpointType.UPDATE_PROMO,
    request,
    { attachAuth: true }
  );
}

export function deletePromo(promoId: PromoId): Promise<DeletePromoResponse> {
  return executeGlobalAppControllerFunction<DeletePromoRequest, DeletePromoResponse>(
    EndpointType.DELETE_PROMO,
    { promoId },
    { attachAuth: true }
  );
}

export function getPriceQuote(request: GetPriceQuoteRequest): Promise<PriceQuote> {
  return executeGlobalAppControllerFunction<GetPriceQuoteRequest, PriceQuote>(
    EndpointType.GET_PRICE_QUOTE,
    request
  );
}
