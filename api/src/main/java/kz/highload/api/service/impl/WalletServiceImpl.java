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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class WalletServiceImpl implements WalletService {
    private final AccountRepository accounts;
    private final TransferRepository transfers;
    private final HistoryRepository history;

    @Override
    @Transactional
    public TransferResult transfer(UUID key, TransferRequest request) {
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
        if (receipt.isEmpty()) {
            // A concurrent request committed this key while we waited for the locks.
            return replay(transfers.find(key).orElseThrow(), request);
        }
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
        return new TransferResult(receipt.get(), true);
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
    public List<HistoryEntry> history(long accountId, long before, int limit) {
        if (!history.accountExists(accountId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown account");
        }
        return history.findPage(accountId, before, limit);
    }

    @Override
    public Optional<Notification> notification(UUID id) {
        var notification = transfers.findNotification(id);
        if (notification.isEmpty() && transfers.find(id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown transfer");
        }
        return notification;
    }
}
