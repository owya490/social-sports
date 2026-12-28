package com.functions.fulfilment.services;

import java.util.AbstractMap.SimpleEntry;
import java.util.List;

import com.functions.fulfilment.models.fulfilmentEntities.FulfilmentEntity;
import com.functions.pricing.models.PriceQuote;

// Keep the quote from the reservation transaction. Promos can change while Stripe creates the checkout.
record StripeCheckoutDetails(List<SimpleEntry<String, FulfilmentEntity>> entities, PriceQuote priceQuote) {
}
