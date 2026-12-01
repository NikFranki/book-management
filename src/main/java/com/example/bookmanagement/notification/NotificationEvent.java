package com.example.bookmanagement.notification;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

public record NotificationEvent(String eventId, String eventType, String recipient, String bookTitle) {
    public String encode() {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        return eventId + "|" + eventType + "|"
                + encoder.encodeToString(recipient.getBytes(StandardCharsets.UTF_8)) + "|"
                + encoder.encodeToString(bookTitle.getBytes(StandardCharsets.UTF_8));
    }

    public static NotificationEvent decode(String encoded) {
        String[] fields = encoded.split("\\|", 4);
        if (fields.length != 4) throw new IllegalArgumentException("Invalid notification event payload");
        Base64.Decoder decoder = Base64.getUrlDecoder();
        return new NotificationEvent(
                fields[0], fields[1],
                new String(decoder.decode(fields[2]), StandardCharsets.UTF_8),
                new String(decoder.decode(fields[3]), StandardCharsets.UTF_8)
        );
    }
}
