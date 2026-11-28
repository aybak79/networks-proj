package com.networksproj.server.dto;

import com.networksproj.server.model.MessageType;

import java.util.UUID;

public record ErrorMessage(
        String id,
        MessageType type,
        String from,
        String to,
        String body,
        long timestamp,
        String ref) {

    public static ErrorMessage of(String to, String reason, String ref) {
        return new ErrorMessage(UUID.randomUUID().toString(), MessageType.ERROR,
                "server", to, reason, System.currentTimeMillis(), ref);
    }
}