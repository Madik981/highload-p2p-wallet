package kz.highload.api.service.impl;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.highload.api.dto.AccountBalance;
import kz.highload.api.dto.HistoryEntry;
import kz.highload.api.dto.Notification;
import kz.highload.api.dto.TransferReceipt;
import kz.highload.api.dto.TransferRequest;
import kz.highload.api.dto.TransferResult;
import kz.highload.api.repository.AccountRepository;
import kz.highload.api.repository.HistoryRepository;
import kz.highload.api.repository.TransferRepository;
import kz.highload.api.service.WalletService;
import kz.highload.contracts.TransferPosted;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.sql.SQLException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class WalletServiceImpl implements WalletService {
    private static final int MAX_ATTEMPTS = 16;
    private static final long RETRY_WINDOW = TimeUnit.SECONDS.toNanos(4);

    private final AccountRepository accounts;
    private final TransferRepository transfers;
    private final HistoryRepository history;

    private final TransactionTemplate transaction;
    private final RestClient.Builder http;
    @Value("${wallet.worker-url}")
    private String workerUrl;

    @Override
    public OpenResult openAccount(long userId, String name, UUID key) {
        String token = key.toString();
        var existing = accounts.findByKey(userId, token);
        if (existing.isEmpty()) {
            try {
                return transaction.execute(status -> new OpenResult(accounts.open(userId, name, token), true));
            } catch (RuntimeException error) {
                if (!isConflict(error)) throw error;
                existing = accounts.findByKey(userId, token);
                if (existing.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Retry with the same Idempotency-Key");
                }
            }
        }
        if (!existing.get().name().equals(name)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key already used with another name");
        }
        return new OpenResult(existing.get(), false);
    }

    @Override
    public TransferResult transfer(UUID key, TransferRequest request) {
        long started = System.nanoTime();
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            if (attempt > 0 && (System.nanoTime() - started >= RETRY_WINDOW || Thread.currentThread().isInterrupted())) {
                break;
            }
            try {
                return transaction.execute(status -> post(key, request));
            } catch (RuntimeException error) {
                // Certification can fail during COMMIT, outside the callback.
                if (!isConflict(error)) {
                    throw error;
                }
                // Back off outside the transaction. Immediate retries can collide with the same hot pair.
                int ceilingMs = Math.min(256, 16 << attempt);
                long delayMs = ThreadLocalRandom.current().nextLong(ceilingMs / 2, ceilingMs);
                long delay = TimeUnit.MILLISECONDS.toNanos(delayMs);
                if (attempt + 1 == MAX_ATTEMPTS || System.nanoTime() - started + delay >= RETRY_WINDOW) {
                    break;
                }
                LockSupport.parkNanos(delay);
            }
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Retry with the same Idempotency-Key");
    }

    private boolean isConflict(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && ("40001".equals(sql.getSQLState())
                    || sql.getErrorCode() == 1213 || sql.getErrorCode() == 1205 || sql.getErrorCode() == 1062)) {
                return true;
            }
        }
        return false;
    }

    private TransferResult post(UUID key, TransferRequest request) {
        long sender = request.senderId();
        long recipient = request.recipientId();
        long amount = request.amountMinor();
        if (sender == recipient) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Sender and recipient must differ");
        }
        var existing = transfers.find(key);
        if (existing.isPresent()) {
            return replay(existing.get(), request);
        }

        var locked = accounts.lockPair(sender, recipient);
        if (locked.size() != 2) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown account");
        }
        var receipt = transfers.insert(key, request);
        var source = locked.get(0).id() == sender ? locked.get(0) : locked.get(1);
        if (source.balanceMinor() < amount) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Insufficient funds");
        }
        accounts.applyDelta(sender, -amount);
        accounts.applyDelta(recipient, amount);
        transfers.appendEntries(key, request);
        var event = TransferPosted.newBuilder()
                .setTransferId(key.toString()).setSenderId(sender)
                .setRecipientId(recipient).setAmountMinor(amount).build();
        transfers.enqueue(key, sender, event.toByteArray());
        return new TransferResult(receipt, true);
    }

    private TransferResult replay(TransferReceipt receipt, TransferRequest request) {
        if (receipt.senderId() != request.senderId() || receipt.recipientId() != request.recipientId()
                || receipt.amountMinor() != request.amountMinor()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key already used with another payload");
        }
        return new TransferResult(receipt, false);
    }

    @Override
    public AccountBalance balance(long accountId) {
        return accounts.find(accountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown account"));
    }

    @Override
    @Transactional(transactionManager = "historyTransactions", readOnly = true)
    public List<HistoryEntry> history(long accountId, long before, int limit) {
        // The session identifies an existing account even before the follower applies registration.
        return history.findPage(accountId, before, limit);
    }

    @Override
    public Optional<Notification> notification(UUID id, long userId) {
        if (transfers.find(id).filter(t -> accounts.owns(userId, t.senderId()) || accounts.owns(userId, t.recipientId())).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown transfer");
        }
        return Optional.ofNullable(http.build().get().uri(workerUrl + "/notifications/{id}", id)
                .retrieve().body(Notification.class));
    }
}
