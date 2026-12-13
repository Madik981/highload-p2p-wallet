package kz.highload.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

public record TransferReceipt(
        UUID id,
        @JsonProperty("sender_id") long senderId,
        @JsonProperty("recipient_id") long recipientId,
        @JsonProperty("amount_minor") long amountMinor,
        @JsonProperty("created_at") OffsetDateTime createdAt) {}
