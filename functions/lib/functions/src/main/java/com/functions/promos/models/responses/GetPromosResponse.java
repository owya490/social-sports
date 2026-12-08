package com.functions.promos.models.responses;

import java.util.List;

import com.functions.promos.models.PromoRecord;

public record GetPromosResponse(List<PromoRecord> promos) {
}
