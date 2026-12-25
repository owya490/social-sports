package com.functions.emails.requests;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class LoopsRequest {
    private String transactionalId;
    private String email;
    private Map<String, ?> dataVariables;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<Map<String, String>> attachments;
}
