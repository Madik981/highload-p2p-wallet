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
        return jdbc.sql("SELECT * FROM notifications WHERE transfer_id = ?")
                .param(transferId).query().listOfRows().stream().findFirst();
    }

    public void insert(UUID transferId, long recipient, long amount, boolean needsReview,
                       int partition, long offset) {
        jdbc.sql("""
                INSERT INTO notifications (transfer_id, recipient_id, amount_minor, needs_review,
                                           partition_id, kafka_offset)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (transfer_id) DO NOTHING
                """).params(transferId, recipient, amount, needsReview, partition, offset).update();
    }
}
