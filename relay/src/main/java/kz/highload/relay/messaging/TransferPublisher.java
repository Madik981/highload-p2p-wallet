package kz.highload.relay.messaging;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;
import kz.highload.relay.repository.OutboxRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class TransferPublisher {
    private static final String TOPIC = "transfers.v1";
    private final OutboxRepository outbox;
    private final KafkaTemplate<String, byte[]> kafka;

    @Scheduled(fixedDelay = 100)
    @Transactional
    public void publishPending() {
        if (!outbox.tryLockPublisher()) {
            return;
        }
        var batch = outbox.pending();
        if (batch.isEmpty()) {
            return;
        }
        int partitions = kafka.partitionsFor(TOPIC).size();
        var deliveries = batch.stream().map(event -> {
            String key = Long.toString(event.senderId());
            return kafka.send(TOPIC, partition(key, partitions), key, event.payload());
        }).toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(deliveries).orTimeout(12, TimeUnit.SECONDS).join();
        outbox.markPublished(batch.stream().map(event -> event.id()).toList());
    }

    // Match librdkafka's CRC32 routing for senders already present in the topic.
    private int partition(String key, int count) {
        var hash = new CRC32();
        hash.update(key.getBytes(StandardCharsets.UTF_8));
        return (int) (hash.getValue() % count);
    }
}
