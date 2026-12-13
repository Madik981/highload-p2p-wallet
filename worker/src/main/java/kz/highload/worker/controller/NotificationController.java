package kz.highload.worker.controller;

import java.util.UUID;
import kz.highload.worker.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class NotificationController {
    private final NotificationRepository notifications;

    @GetMapping("/notifications/{id}")
    public ResponseEntity<?> get(@PathVariable UUID id) {
        var notification = notifications.find(id);
        if (notification.isEmpty()) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(notification.get());
    }
}
