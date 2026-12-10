package com.pesabook.ledger;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Where the last page ended. Opaque to callers, so the ordering behind it can
 * change without breaking anyone who stored one.
 */
public record QueueCursor(Instant createdAt, UUID id) {

    public static QueueCursor after(Transfer last) {
        return new QueueCursor(last.getCreatedAt(), last.getId());
    }

    public String encode() {
        String raw = createdAt + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static QueueCursor decode(String token) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            String[] parts = raw.split("\\|", 2);
            return new QueueCursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("cursor is not one this API issued");
        }
    }
}
