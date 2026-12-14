package kz.highload.worker.service.impl;

import java.util.UUID;
import kz.highload.contracts.TransferPosted;
import kz.highload.worker.repository.NotificationRepository;
import kz.highload.worker.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {
    private static final int TRANSFERS_PER_MINUTE = 5;
    private final NotificationRepository notifications;

    @Override
    @Transactional
    public void record(TransferPosted transfer, int partition, long offset) {
        notifications.insert(UUID.fromString(transfer.getTransferId()), transfer.getSenderId(),
                transfer.getRecipientId(), transfer.getAmountMinor(), transfer.getOccurredAtMs(), partition, offset);
    }

    @Scheduled(fixedDelay = 500)
    public void reviewPending() {
        notifications.reviewBatch(TRANSFERS_PER_MINUTE);
    }
}
