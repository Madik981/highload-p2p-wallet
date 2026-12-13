package kz.highload.relay.repository;

import java.util.List;
import kz.highload.relay.entity.PendingTransfer;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class OutboxRepository {
    private final JdbcClient jdbc;

    public boolean tryLockPublisher() {
        return jdbc.sql("SELECT pg_try_advisory_xact_lock(41001)").query(Boolean.class).single();
    }

    public List<PendingTransfer> pending() {
        return jdbc.sql("""
                SELECT id, sender_id, payload FROM deliveries
                WHERE published_at IS NULL ORDER BY id LIMIT 100
                """).query(PendingTransfer.class).list();
    }

    public void markPublished(List<Long> ids) {
        jdbc.sql("UPDATE deliveries SET published_at = clock_timestamp() WHERE id IN (:ids)")
                .param("ids", ids).update();
    }
}
