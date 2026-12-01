package com.example.bookmanagement.notification;

import java.time.Instant;

public record NotificationResponse(Long id, String title, String message, Instant createdAt, Instant readAt) {}
