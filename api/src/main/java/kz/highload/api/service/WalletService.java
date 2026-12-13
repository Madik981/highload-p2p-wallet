package kz.highload.api.service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.highload.api.dto.AccountBalance;
import kz.highload.api.dto.HistoryEntry;
import kz.highload.api.dto.Notification;
import kz.highload.api.repository.AccountRepository.OwnedAccount;
import kz.highload.api.dto.TransferRequest;
import kz.highload.api.dto.TransferResult;

public interface WalletService {
    record OpenResult(OwnedAccount account, boolean created) {}
    OpenResult openAccount(long userId, String name, UUID key);
    TransferResult transfer(UUID key, TransferRequest request);
    TransferResult reverse(UUID originalId, long userId);
    AccountBalance balance(long accountId);
    List<HistoryEntry> history(long accountId, long before, int limit);
    Optional<Notification> notification(UUID id, long userId);
}
