package kz.highload.relay.entity;

public record PendingTransfer(long id, long senderId, byte[] payload) {}
