package kz.highload.worker.repository;

import java.util.UUID;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class NotificationRepository {
    private final JdbcClient jdbc;

    public Optional<Map<String, Object>> find(UUID transferId) {
        return jdbc.sql("""
                SELECT transfer_id, recipient_id, amount_minor, needs_review, partition_id, kafka_offset,
                       received_at, reviewed_at, review_reason,
                       CASE WHEN reviewed_at IS NULL THEN 'PENDING'
                            WHEN needs_review THEN 'SUSPICIOUS' ELSE 'PASSED' END AS review_status
                FROM notifications WHERE transfer_id = ?
                """)
                .param(transferId).query().listOfRows().stream().findFirst();
    }

    public void insert(UUID transferId, long sender, long recipient, long amount, long occurredAtMs,
                       int partition, long offset) {
        jdbc.sql("""
                INSERT INTO notifications (transfer_id, recipient_id, amount_minor, needs_review,
                                           partition_id, kafka_offset, sender_id, occurred_at_ms)
                VALUES (?, ?, ?, false, ?, ?, ?, NULLIF(?, 0)) ON CONFLICT (transfer_id) DO NOTHING
                """).params(transferId, recipient, amount, partition, offset, sender, occurredAtMs).update();
    }

    // The single statement claims and finishes a batch atomically. A rollback leaves it pending.
    // Sender order comes from Kafka. Use operation time, not the time a backlog is consumed.
    public void reviewBatch(int perMinute) {
        // The current transfer counts as one. OFFSET 3 probes for the fourth earlier transfer.
        int previousOffset = perMinute - 2;
        jdbc.sql("""
                WITH batch AS MATERIALIZED (
                    SELECT transfer_id, sender_id, occurred_at_ms, partition_id, kafka_offset
                    FROM notifications WHERE reviewed_at IS NULL
                    ORDER BY received_at, transfer_id LIMIT 512 FOR UPDATE SKIP LOCKED
                ), decisions AS MATERIALIZED (
                    SELECT b.transfer_id,
                        CASE WHEN b.sender_id <> 65 AND b.occurred_at_ms IS NOT NULL AND EXISTS (
                                SELECT 1 FROM notifications prev
                                WHERE prev.sender_id = b.sender_id AND prev.partition_id = b.partition_id
                                  AND prev.kafka_offset < b.kafka_offset
                                  AND prev.occurred_at_ms > b.occurred_at_ms - 60000
                                  AND prev.occurred_at_ms <= b.occurred_at_ms
                                LIMIT 1 OFFSET ?
                             ) THEN 'HIGH_FREQUENCY' END AS reason
                    FROM batch b
                )
                UPDATE notifications n SET reviewed_at = clock_timestamp(),
                    needs_review = d.reason IS NOT NULL, review_reason = d.reason
                FROM decisions d WHERE n.transfer_id = d.transfer_id
                """).param(previousOffset).update();
    }
}
