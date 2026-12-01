package com.example.bookmanagement.borrowing;

import java.time.Instant;

public class BorrowApplication {
    private Long id;
    private Long bookId;
    private String borrowerName;
    private Instant requestedAt;
    private BorrowRequestStatus status;
    private Instant decidedAt;
    private String decidedBy;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getBookId() { return bookId; }
    public void setBookId(Long bookId) { this.bookId = bookId; }
    public String getBorrowerName() { return borrowerName; }
    public void setBorrowerName(String borrowerName) { this.borrowerName = borrowerName; }
    public Instant getRequestedAt() { return requestedAt; }
    public void setRequestedAt(Instant requestedAt) { this.requestedAt = requestedAt; }
    public BorrowRequestStatus getStatus() { return status; }
    public void setStatus(BorrowRequestStatus status) { this.status = status; }
    public Instant getDecidedAt() { return decidedAt; }
    public void setDecidedAt(Instant decidedAt) { this.decidedAt = decidedAt; }
    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String decidedBy) { this.decidedBy = decidedBy; }
}
