package kz.highload.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

public record Notification(
        @JsonProperty("transfer_id") UUID transferId,
        @JsonProperty("recipient_id") long recipientId,
        @JsonProperty("amount_minor") long amountMinor,
        @JsonProperty("needs_review") boolean needsReview,
        @JsonProperty("partition_id") int partitionId,
        @JsonProperty("kafka_offset") long kafkaOffset,
        @JsonProperty("received_at") OffsetDateTime receivedAt) {}
