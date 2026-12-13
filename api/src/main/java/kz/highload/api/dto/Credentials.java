package kz.highload.api.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record Credentials(
        @NotNull @Pattern(regexp = "[\\p{L}0-9_]{3,32}") String login,
        @NotNull @Size(min = 8, max = 72) String password) {
    @Override
    public String toString() {
        return "Credentials[redacted]";
    }
}
