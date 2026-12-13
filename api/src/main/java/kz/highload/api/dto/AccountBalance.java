package kz.highload.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record AccountBalance(
        long id,
        @JsonProperty("balance_minor") long balanceMinor) {}
