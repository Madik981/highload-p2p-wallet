package kz.highload.api.controller;

import static kz.highload.api.repository.AccountRepository.DEMO_RESERVE;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.highload.api.dto.AccountBalance;
import kz.highload.api.dto.HistoryEntry;
import kz.highload.api.dto.Notification;
import kz.highload.api.dto.Profile;
import kz.highload.api.dto.TransferReceipt;
import kz.highload.api.dto.TransferRequest;
import kz.highload.api.dto.TransferResult;
import kz.highload.api.repository.AccountRepository.OwnedAccount;
import kz.highload.api.repository.AccountRepository;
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
    private final AccountRepository accounts;

    private void requireOwner(long owner, long accountId) {
        if (!accounts.owns(owner, accountId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account access denied");
        }
    }

    // Validate before opening a transaction so a client error cannot become a JDBC 503.
    @ModelAttribute
    void selectNode(HttpServletRequest request,
                    @SessionAttribute(value = Profile.SESSION_KEY, required = false) Profile profile) {
        if (profile == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Login required");
        }
        request.setAttribute("owner", profile.userId());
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

    public record NewAccount(@NotBlank @Size(max = 60) String name) {}

    @GetMapping("/accounts")
    public List<OwnedAccount> list(@RequestAttribute("owner") long owner) {
        return accounts.list(owner);
    }

    @PostMapping(value = "/accounts", consumes = "application/json")
    public ResponseEntity<OwnedAccount> open(@RequestAttribute("owner") long owner,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody NewAccount input) {
        var account = service.openAccount(owner, input.name().strip(), key);
        return ResponseEntity.status(account.created() ? HttpStatus.CREATED : HttpStatus.OK).body(account.account());
    }

    @WalletNode
    @GetMapping("/accounts/{accountId}")
    public AccountBalance balance(@PathVariable long accountId, @RequestAttribute("owner") long owner) {
        requireOwner(owner, accountId);
        return service.balance(accountId);
    }

    @WalletNode
    @GetMapping("/accounts/{accountId}/history")
    public List<HistoryEntry> history(
            @RequestAttribute("owner") long owner,
            @PathVariable long accountId,
            @RequestParam(defaultValue = "9223372036854775807") @Positive long before,
            @RequestParam(defaultValue = "20") @Positive @Max(100) int limit) {
        requireOwner(owner, accountId);
        return service.history(accountId, before, limit);
    }

    @WalletNode
    @PostMapping(value = "/transfers", consumes = "application/json")
    @ApiResponse(responseCode = "201", description = "Transfer committed", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "200", description = "Existing receipt", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "Insufficient funds or a conflicting key")
    public ResponseEntity<TransferReceipt> transfer(
            @RequestAttribute("owner") long owner,
            @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody TransferRequest request) {
        requireOwner(owner, request.senderId());
        if (request.recipientId() == DEMO_RESERVE) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown account");
        }
        return transferResponse(service.transfer(key, request));
    }

    @WalletNode
    @PostMapping("/transfers/{transferId}/reverse")
    @ApiResponse(responseCode = "201", description = "Reversal committed", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "200", description = "Existing reversal receipt", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Transfer unavailable to this user")
    @ApiResponse(responseCode = "409", description = "Insufficient funds in the original recipient's account")
    @ApiResponse(responseCode = "422", description = "Transfer type cannot be reversed")
    public ResponseEntity<TransferReceipt> reverse(@PathVariable UUID transferId, @RequestAttribute("owner") long owner) {
        return transferResponse(service.reverse(transferId, owner));
    }

    public record TopUp(@Positive @Max(10_000_000) @JsonProperty("amount_minor") long amountMinor) {}

    @WalletNode
    @PostMapping(value = "/accounts/{accountId}/top-ups", consumes = "application/json")
    public ResponseEntity<TransferReceipt> topUp(
            @RequestAttribute("owner") long owner, @PathVariable long accountId,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody TopUp input) {
        requireOwner(owner, accountId);
        var request = new TransferRequest(DEMO_RESERVE, accountId, input.amountMinor());
        return transferResponse(service.transfer(key, request));
    }

    private ResponseEntity<TransferReceipt> transferResponse(TransferResult result) {
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.receipt());
    }

    @WalletNode
    @GetMapping("/transfers/{transferId}/notification")
    @ApiResponse(responseCode = "200", description = "Notification stored",
            content = @Content(schema = @Schema(implementation = Notification.class)))
    @ApiResponse(responseCode = "202", description = "Pending delivery")
    public ResponseEntity<?> notification(@PathVariable UUID transferId, @RequestAttribute("owner") long owner) {
        var notification = service.notification(transferId, owner);
        if (notification.isEmpty()) {
            return ResponseEntity.accepted().body(Map.of("status", "pending", "review_status", "PENDING"));
        }
        return ResponseEntity.ok(notification.get());
    }
}
