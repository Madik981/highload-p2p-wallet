package kz.highload.api.repository;

import java.util.List;
import kz.highload.api.dto.HistoryEntry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class HistoryRepository {
    private final JdbcClient replica;

    public HistoryRepository(@Qualifier("replicaJdbc") JdbcClient replica) {
        this.replica = replica;
    }

    public boolean accountExists(long accountId) {
        return replica.sql("SELECT EXISTS (SELECT 1 FROM accounts WHERE id = ?)")
                .param(accountId).query(Boolean.class).single();
    }

    public List<HistoryEntry> findPage(long accountId, long before, int limit) {
        return replica.sql("""
                SELECT l.id, l.transfer_id, l.delta_minor, t.created_at, t.sender_id, t.recipient_id
                FROM ledger_entries l JOIN transfers t ON t.id = l.transfer_id
                WHERE l.account_id = ? AND l.id < ?
                ORDER BY l.id DESC LIMIT ?
                """).params(accountId, before, limit).query(HistoryEntry.class).list();
    }
}
