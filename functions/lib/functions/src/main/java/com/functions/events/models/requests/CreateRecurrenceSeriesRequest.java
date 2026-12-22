package com.functions.events.models.requests;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.functions.events.models.RecurrencePattern;
import com.functions.events.models.ReservedSlot;
import com.functions.utils.JavaUtils;

public record CreateRecurrenceSeriesRequest(
        String recurrenceTemplateId,
        Map<String, Object> eventData,
        List<String> dates,
        String startTime,
        String timeZone,
        Integer createDaysBefore,
        Boolean recurrenceEnabled,
        List<ReservedSlot> reservedSlots,
        RecurrencePattern pattern) {
    public String requestHash() throws JsonProcessingException, NoSuchAlgorithmException {
        byte[] payload = JavaUtils.objectMapper.writer(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .writeValueAsBytes(this);
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
    }
}
