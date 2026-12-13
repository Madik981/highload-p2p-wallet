package kz.highload.api.messaging;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class OutboxDispatcher {
    public record Event(String transferId, long senderId, byte[] payload) {}

    private final JdbcClient jdbc;
    private final RestClient relay;

    public OutboxDispatcher(JdbcClient jdbc, RestClient.Builder http, @Value("${wallet.relay-url}") String url) {
        this.jdbc = jdbc;
        this.relay = http.baseUrl(url).build();
    }

    @Scheduled(fixedDelay = 100)
    public void dispatch() {
        var batch = jdbc.sql("""
                SELECT transfer_id, sender_id, payload FROM outbox
                WHERE dispatched_at IS NULL ORDER BY id, sender_id LIMIT 100
                """).query(Event.class).list();
        if (batch.isEmpty()) {
            return;
        }
        relay.post().uri("/deliveries").body(batch).retrieve().toBodilessEntity();
        // A lost HTTP acknowledgement causes a safe replay at the relay's unique key.
        jdbc.sql("""
                UPDATE outbox SET dispatched_at = CURRENT_TIMESTAMP(6)
                WHERE transfer_id IN (:ids) AND dispatched_at IS NULL
                """).param("ids", batch.stream().map(Event::transferId).toList()).update();
    }
}
