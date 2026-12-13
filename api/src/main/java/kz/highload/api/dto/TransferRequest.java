package kz.highload.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Positive;

public record TransferRequest(
        @JsonProperty("sender_id") @Positive long senderId,
        @JsonProperty("recipient_id") @Positive long recipientId,
        @JsonProperty("amount_minor") @Positive long amountMinor) {}
