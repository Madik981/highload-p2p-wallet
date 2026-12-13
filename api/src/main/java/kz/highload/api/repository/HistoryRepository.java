package kz.highload.api.repository;

import java.util.List;
import kz.highload.api.dto.HistoryEntry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class HistoryRepository {
    private final JdbcClient jdbc;

    public HistoryRepository(@Qualifier("historyJdbc") JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<HistoryEntry> findPage(long accountId, long before, int limit) {
        return jdbc.sql("""
                SELECT l.id, l.transfer_id, l.delta_minor, t.created_at, t.sender_id, t.recipient_id,
                       original.original_id AS original_transfer_id, reversal.reversal_id AS reversal_transfer_id
                FROM ledger_entries l JOIN transfers t ON t.id = l.transfer_id
                LEFT JOIN transfer_reversals original ON original.reversal_id = t.id
                LEFT JOIN transfer_reversals reversal ON reversal.original_id = t.id
                WHERE l.account_id = ? AND l.id < ?
                ORDER BY l.id DESC LIMIT ?
                """).params(accountId, before, limit).query(HistoryEntry.class).list();
    }
}
