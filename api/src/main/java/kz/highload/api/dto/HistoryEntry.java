package kz.highload.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

public record HistoryEntry(
        long id,
        @JsonProperty("transfer_id") UUID transferId,
        @JsonProperty("delta_minor") long deltaMinor,
        @JsonProperty("created_at") OffsetDateTime createdAt,
        @JsonProperty("sender_id") long senderId,
        @JsonProperty("recipient_id") long recipientId,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("original_transfer_id") UUID originalTransferId,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("reversal_transfer_id") UUID reversalTransferId) {}
