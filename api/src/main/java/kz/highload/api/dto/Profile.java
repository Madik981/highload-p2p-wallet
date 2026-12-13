package kz.highload.api.dto;

public record Profile(long userId, long accountId, String login) {
    public static final String SESSION_KEY = "walletProfile";
}
