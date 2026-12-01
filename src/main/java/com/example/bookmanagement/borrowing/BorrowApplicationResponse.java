package com.example.bookmanagement.borrowing;

import java.time.Instant;

public record BorrowApplicationResponse(
        Long id,
        Long bookId,
        String bookTitle,
        String borrowerName,
        Instant requestedAt,
        BorrowRequestStatus status,
        Instant decidedAt,
        String decidedBy
) {}
