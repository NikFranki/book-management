package com.example.bookmanagement.notification;

import java.time.Instant;

public record OutboxEvent(String id, String eventType, String payload, Instant createdAt) {}
