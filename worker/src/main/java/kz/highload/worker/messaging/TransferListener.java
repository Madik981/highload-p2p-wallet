package kz.highload.worker.messaging;

import com.google.protobuf.InvalidProtocolBufferException;
import kz.highload.contracts.TransferPosted;
import kz.highload.worker.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TransferListener {
    private final NotificationService notifications;

    @KafkaListener(topics = "transfers.v1")
    public void receive(ConsumerRecord<String, byte[]> record) throws InvalidProtocolBufferException {
        var transfer = TransferPosted.parseFrom(record.value());
        notifications.record(transfer, record.partition(), record.offset());
    }
}
