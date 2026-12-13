package kz.highload.worker.service.impl;

import java.util.UUID;
import kz.highload.contracts.TransferPosted;
import kz.highload.worker.repository.NotificationRepository;
import kz.highload.worker.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {
    private static final long REVIEW_THRESHOLD_MINOR = 1_000_000;
    private final NotificationRepository notifications;

    @Override
    @Transactional
    public void record(TransferPosted transfer, int partition, long offset) {
        notifications.insert(UUID.fromString(transfer.getTransferId()), transfer.getRecipientId(),
                transfer.getAmountMinor(), transfer.getAmountMinor() >= REVIEW_THRESHOLD_MINOR,
                partition, offset);
    }
}
