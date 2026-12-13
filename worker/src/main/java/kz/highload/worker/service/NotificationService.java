package kz.highload.worker.service;

import kz.highload.contracts.TransferPosted;

public interface NotificationService {
    void record(TransferPosted transfer, int partition, long offset);
}
