package kz.highload.api.controller;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.highload.api.dto.AccountBalance;
import kz.highload.api.dto.HistoryEntry;
import kz.highload.api.dto.Notification;
import kz.highload.api.dto.TransferReceipt;
import kz.highload.api.dto.TransferRequest;
import kz.highload.api.service.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class WalletController {
    private final WalletService service;

    // Validate before opening a transaction so a client error cannot become a JDBC 503.
    @ModelAttribute
    void selectNode(HttpServletRequest request) {
        var values = request.getHeaders("X-Wallet-Leader");
        if (values.hasMoreElements()) {
            String value = values.nextElement();
            if (values.hasMoreElements() || !value.matches("[123]")) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Expected X-Wallet-Leader 1, 2 or 3");
            }
            request.setAttribute("wallet.leader", Integer.valueOf(value));
        }
    }

    @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
    @Parameter(name = "X-Wallet-Leader", in = ParameterIn.HEADER,
            description = "Select the leader or its history follower. Omit for round-robin.",
            schema = @Schema(allowableValues = {"1", "2", "3"}))
    private @interface WalletNode {}

    @WalletNode
    @GetMapping("/accounts/{accountId}")
    public AccountBalance balance(@PathVariable long accountId) {
        return service.balance(accountId);
    }

    @WalletNode
    @GetMapping("/accounts/{accountId}/history")
    public List<HistoryEntry> history(
            @PathVariable long accountId,
            @RequestParam(defaultValue = "9223372036854775807") @Positive long before,
            @RequestParam(defaultValue = "20") @Positive @Max(100) int limit) {
        return service.history(accountId, before, limit);
    }

    @WalletNode
    @PostMapping("/transfers")
    @ApiResponse(responseCode = "201", description = "Transfer committed", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "200", description = "Existing receipt", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "Insufficient funds or a conflicting key")
    public ResponseEntity<TransferReceipt> transfer(
            @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody TransferRequest request) {
        var result = service.transfer(key, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.receipt());
    }

    @WalletNode
    @GetMapping("/transfers/{transferId}/notification")
    @ApiResponse(responseCode = "200", description = "Notification stored",
            content = @Content(schema = @Schema(implementation = Notification.class)))
    @ApiResponse(responseCode = "202", description = "Pending delivery")
    public ResponseEntity<?> notification(@PathVariable UUID transferId) {
        var notification = service.notification(transferId);
        if (notification.isEmpty()) {
            return ResponseEntity.accepted().body(Map.of("status", "pending"));
        }
        return ResponseEntity.ok(notification.get());
    }
}
