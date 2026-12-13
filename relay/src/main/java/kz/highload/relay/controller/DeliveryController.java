package kz.highload.relay.controller;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class DeliveryController {
    public record Event(UUID transferId, long senderId, byte[] payload) {}

    private final JdbcTemplate jdbc;

    @PostMapping("/deliveries")
    @Transactional
    public void accept(@RequestBody List<Event> events) {
        jdbc.batchUpdate("""
                INSERT INTO deliveries (transfer_id, sender_id, payload)
                VALUES (?, ?, ?) ON CONFLICT (transfer_id) DO NOTHING
                """, events, 100, (statement, event) -> {
            statement.setObject(1, event.transferId());
            statement.setLong(2, event.senderId());
            statement.setBytes(3, event.payload());
        });
    }
}
