package kz.highload.api.repository;

import java.util.Optional;
import java.util.UUID;
import kz.highload.api.dto.Notification;
import kz.highload.api.dto.TransferReceipt;
import kz.highload.api.dto.TransferRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class TransferRepository {
    private final JdbcClient jdbc;

    public Optional<TransferReceipt> find(UUID id) {
        return jdbc.sql("SELECT * FROM transfers WHERE id = ?")
                .param(id).query(TransferReceipt.class).optional();
    }

    public Optional<TransferReceipt> insert(UUID id, TransferRequest request) {
        return jdbc.sql("""
                INSERT INTO transfers (id, sender_id, recipient_id, amount_minor)
                VALUES (?, ?, ?, ?) ON CONFLICT (id) DO NOTHING RETURNING *
                """).params(id, request.senderId(), request.recipientId(), request.amountMinor())
                .query(TransferReceipt.class).optional();
    }

    public void appendEntries(UUID id, TransferRequest request) {
        jdbc.sql("""
                INSERT INTO ledger_entries (transfer_id, account_id, delta_minor)
                VALUES (?, ?, ?), (?, ?, ?)
                """).params(id, request.senderId(), -request.amountMinor(),
                            id, request.recipientId(), request.amountMinor()).update();
    }

    public void enqueue(UUID id, long senderId, byte[] payload) {
        jdbc.sql("INSERT INTO outbox (transfer_id, sender_id, payload) VALUES (?, ?, ?)")
                .params(id, senderId, payload).update();
    }

    public Optional<Notification> findNotification(UUID id) {
        return jdbc.sql("SELECT * FROM notifications WHERE transfer_id = ?")
                .param(id).query(Notification.class).optional();
    }
}
