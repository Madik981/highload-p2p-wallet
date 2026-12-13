package kz.highload.api.repository;

import java.util.Optional;
import java.util.UUID;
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
                .param(id.toString()).query(TransferReceipt.class).optional();
    }

    public TransferReceipt insert(UUID id, TransferRequest request) {
        return jdbc.sql("""
                INSERT INTO transfers (id, sender_id, recipient_id, amount_minor)
                VALUES (?, ?, ?, ?) RETURNING *
                """).params(id.toString(), request.senderId(), request.recipientId(), request.amountMinor())
                .query(TransferReceipt.class).single();
    }

    public void appendEntries(UUID id, TransferRequest request) {
        jdbc.sql("""
                INSERT INTO ledger_entries (transfer_id, account_id, id, delta_minor)
                SELECT ?, id, last_entry, IF(id = ?, -?, ?) FROM accounts WHERE id IN (?, ?)
                """).params(id.toString(), request.senderId(), request.amountMinor(), request.amountMinor(),
                            request.senderId(), request.recipientId()).update();
    }

    public void enqueue(UUID id, long senderId, byte[] payload) {
        jdbc.sql("""
                INSERT INTO outbox (transfer_id, sender_id, id, payload)
                SELECT ?, id, last_entry, ? FROM accounts WHERE id = ?
                """).params(id.toString(), payload, senderId).update();
    }
}
