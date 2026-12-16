package com.example.bookmanagement.borrowing;

import com.example.bookmanagement.book.Book;
import com.example.bookmanagement.book.BookRepository;
import com.example.bookmanagement.notification.NotificationRepository;
import com.example.bookmanagement.notification.OutboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:borrow-service-tests;DB_CLOSE_DELAY=-1",
        "app.messaging.rabbitmq.enabled=false",
        "spring.cache.type=simple",
        "logging.file.name="
})
class BorrowServiceIntegrationTests {

    @Autowired
    private BorrowService borrowService;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private BorrowRepository borrowRepository;

    @Autowired
    private BorrowApplicationRepository borrowApplicationRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private OutboxRepository outboxRepository;

    @Autowired
    private BorrowApplicationController controller;

    @Test
    void repeatingPendingRequestReusesApplicationAndNotification() {
        var request = new BorrowRequest(saveBook(1).getId());
        var first = borrowService.requestBorrow(request, "reader-a");
        var second = borrowService.requestBorrow(request, "reader-a");

        assertEquals(first.id(), second.id());
        assertEquals(1, borrowService.countPendingApplications());
        assertEquals(1, notificationRepository.findAllForUser("reader-a").size());
        assertEquals(1, bookRepository.findById(request.bookId()).orElseThrow().getAvailableCopies());
    }

    @Test
    void readerCannotApproveOrRejectAnotherReadersApplication() {
        var id = borrowService.requestBorrow(new BorrowRequest(saveBook(1).getId()), "reader-a").id();
        var reader = new TestingAuthenticationToken("reader-b", null, "ROLE_USER");

        assertEquals(FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.approve(id, reader)).getStatusCode());
        assertEquals(FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.reject(id, reader)).getStatusCode());
        assertEquals(1, borrowService.countPendingApplications());
        assertEquals(0, borrowRepository.count());
        assertTrue(controller.list(reader).isEmpty());
    }

    @Test
    void rejectedRequestCannotBeApprovedButReaderCanApplyAgain() {
        var request = new BorrowRequest(saveBook(1).getId());
        var id = borrowService.requestBorrow(request, "reader-a").id();
        borrowService.rejectApplication(id, "admin");

        assertEquals(CONFLICT, assertThrows(ResponseStatusException.class,
                () -> borrowService.approveApplication(id, "other-admin")).getStatusCode());
        var rejected = borrowApplicationRepository.findResponseById(id).orElseThrow();
        assertEquals(BorrowRequestStatus.REJECTED, rejected.status());
        assertEquals("admin", rejected.decidedBy());
        assertEquals(0, borrowRepository.count());
        assertEquals(1, bookRepository.findById(request.bookId()).orElseThrow().getAvailableCopies());
        assertEquals(2, notificationRepository.findAllForUser("reader-a").size());
        assertEquals(BorrowRequestStatus.PENDING, borrowService.requestBorrow(request, "reader-a").status());
    }

    @Test
    void concurrentApprovalsOfSameRequestConsumeOnlyOneOfTwoCopies() throws Exception {
        Book book = saveBook(2);
        var id = borrowService.requestBorrow(new BorrowRequest(book.getId()), "reader-a").id();

        raceApprovals(id, id);

        assertEquals(1, bookRepository.findById(book.getId()).orElseThrow().getAvailableCopies());
        assertEquals(1, borrowRepository.count());
        assertEquals(0, borrowService.countPendingApplications());
        assertEquals(2, notificationRepository.findAllForUser("reader-a").size());
    }

    @Test
    void competingReadersOnlyOneGetsLastCopyAndOtherCanBorrowAfterReturn() throws Exception {
        Book book = saveBook(1);
        var request = new BorrowRequest(book.getId());
        var start = new CyclicBarrier(2);
        BorrowApplicationResponse first;
        BorrowApplicationResponse second;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return borrowService.requestBorrow(request, "reader-a");
            });
            var b = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return borrowService.requestBorrow(request, "reader-b");
            });
            first = a.get(10, TimeUnit.SECONDS);
            second = b.get(10, TimeUnit.SECONDS);
        }
        assertEquals(2, borrowService.countPendingApplications());
        raceApprovals(first.id(), second.id());

        assertEquals(0, bookRepository.findById(book.getId()).orElseThrow().getAvailableCopies());
        assertEquals(1, borrowRepository.count());
        assertEquals(1, borrowService.countPendingApplications());
        var record = borrowService.findAll("admin", true).getFirst();
        var waiting = record.borrowerName().equals("reader-a") ? second : first;
        assertEquals(waiting.id(), borrowApplicationRepository.findPending().getFirst().id());
        assertEquals(1, notificationRepository.findAllForUser(waiting.borrowerName()).size());

        borrowService.returnBook(record.id(), record.borrowerName(), false);
        assertEquals(BorrowRequestStatus.APPROVED, borrowService.approveApplication(waiting.id(), "admin").status());
        assertEquals(0, bookRepository.findById(book.getId()).orElseThrow().getAvailableCopies());
    }

    private void raceApprovals(Long first, Long second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> tryApproval(first, "admin-a", barrier));
            var b = pool.submit(() -> tryApproval(second, "admin-b", barrier));
            assertNotEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS),
                    "Exactly one approval should succeed and the other should conflict");
        }
    }

    private boolean tryApproval(Long id, String admin, CyclicBarrier barrier) throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try {
            assertEquals(BorrowRequestStatus.APPROVED, borrowService.approveApplication(id, admin).status());
            return true;
        } catch (ResponseStatusException exception) {
            assertEquals(CONFLICT, exception.getStatusCode());
            return false;
        }
    }


    @BeforeEach
    void clearBorrowingData() {
        notificationRepository.deleteAll();
        outboxRepository.deleteAll();
        borrowApplicationRepository.deleteAll();
        borrowRepository.deleteAll();
        bookRepository.deleteAll();
    }

    @Test
    void borrowingRequiresApprovalBeforeReducingInventoryAndCreatingRecord() {
        Book book = saveBook(2);

        BorrowApplicationResponse application = borrowService.requestBorrow(new BorrowRequest(book.getId()), "reader-a");

        assertEquals(BorrowRequestStatus.PENDING, application.status());
        assertEquals(2, bookRepository.findById(book.getId()).orElseThrow().getAvailableCopies());
        assertEquals(0, borrowRepository.count());
        assertEquals(1, notificationRepository.findAllForUser("reader-a").size());

        borrowService.approveApplication(application.id(), "admin");
        BorrowResponse response = borrowService.findAll("reader-a", false).get(0);

        assertEquals(book.getId(), response.bookId());
        assertEquals("reader-a", response.borrowerName());
        assertNull(response.returnedAt());
        assertNotNull(response.borrowedAt());
        assertEquals(response.borrowedAt().plus(Duration.ofDays(BorrowRecord.BORROW_PERIOD_DAYS)), response.dueAt());
        assertEquals(BorrowStatus.BORROWING, response.status());
        assertEquals(1, bookRepository.findById(book.getId()).orElseThrow().getAvailableCopies());
        assertEquals(1, borrowRepository.count());
    }

    @Test
    void returningBookRestoresAvailableCopiesAndMarksRecordReturned() {
        Book book = saveBook(1);
        BorrowResponse borrowed = approveBorrow(book, "reader-a");

        BorrowResponse returned = borrowService.returnBook(borrowed.id(), "reader-a", false);

        assertNotNull(returned.returnedAt());
        assertEquals(BorrowStatus.RETURNED, returned.status());
        assertEquals(1, bookRepository.findById(book.getId()).orElseThrow().getAvailableCopies());
        assertNotNull(borrowRepository.findById(borrowed.id()).orElseThrow().getReturnedAt());
    }

    @Test
    void borrowingBookWithNoAvailableCopiesReturnsConflictWithoutCreatingRecord() {
        Book book = saveBook(0);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> approveBorrow(book, "reader-a")
        );

        assertEquals(CONFLICT, exception.getStatusCode());
        assertEquals(0, borrowRepository.count());
        assertEquals(0, bookRepository.findById(book.getId()).orElseThrow().getAvailableCopies());
    }

    @Test
    void returningAnotherReadersRecordIsForbiddenAndDoesNotChangeInventory() {
        Book book = saveBook(1);
        BorrowResponse borrowed = approveBorrow(book, "reader-a");

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> borrowService.returnBook(borrowed.id(), "reader-b", false)
        );

        assertEquals(FORBIDDEN, exception.getStatusCode());
        assertEquals(0, bookRepository.findById(book.getId()).orElseThrow().getAvailableCopies());
        assertNull(borrowRepository.findById(borrowed.id()).orElseThrow().getReturnedAt());
    }

    @Test
    void returningSameRecordTwiceDoesNotIncreaseInventoryTwice() {
        Book book = saveBook(1);
        BorrowResponse borrowed = approveBorrow(book, "reader-a");
        borrowService.returnBook(borrowed.id(), "reader-a", false);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> borrowService.returnBook(borrowed.id(), "reader-a", false)
        );

        assertEquals(CONFLICT, exception.getStatusCode());
        assertEquals(1, bookRepository.findById(book.getId()).orElseThrow().getAvailableCopies());
        assertTrue(borrowRepository.findById(borrowed.id()).orElseThrow().getReturnedAt() != null);
    }

    @Test
    void activeRecordPastDueDateIsMarkedOverdue() {
        Book book = saveBook(0);
        Instant borrowedAt = Instant.now().minus(Duration.ofDays(BorrowRecord.BORROW_PERIOD_DAYS + 1));
        BorrowRecord record = borrowRepository.saveAndFlush(new BorrowRecord(
                book,
                "reader-a",
                borrowedAt,
                borrowedAt.plus(Duration.ofDays(BorrowRecord.BORROW_PERIOD_DAYS))
        ));

        BorrowResponse response = BorrowResponse.from(record);

        assertEquals(BorrowStatus.OVERDUE, response.status());
    }

    @Test
    void legacyRecordWithoutStoredDueDateUsesTheDefaultBorrowingPeriod() {
        Book book = saveBook(0);
        Instant borrowedAt = Instant.now().minus(Duration.ofDays(5));
        BorrowRecord legacyRecord = borrowRepository.saveAndFlush(new BorrowRecord(book, "reader-a", borrowedAt));

        assertEquals(borrowedAt.plus(Duration.ofDays(BorrowRecord.BORROW_PERIOD_DAYS)), legacyRecord.getDueAt());
    }

    @Test
    void adminCanEditDueDateAndAnOverdueRecordBecomesActiveAgain() {
        Book book = saveBook(1);
        Instant borrowedAt = Instant.now().minus(Duration.ofDays(BorrowRecord.BORROW_PERIOD_DAYS + 2));
        BorrowRecord record = borrowRepository.saveAndFlush(new BorrowRecord(
                book,
                "reader-a",
                borrowedAt,
                borrowedAt.plus(Duration.ofDays(BorrowRecord.BORROW_PERIOD_DAYS))
        ));
        assertEquals(BorrowStatus.OVERDUE, record.getStatus());
        Instant newDueAt = Instant.now().plus(Duration.ofDays(14));

        BorrowResponse updated = borrowService.updateDueDate(record.getId(), newDueAt, true);

        assertEquals(newDueAt, updated.dueAt());
        assertEquals(BorrowStatus.BORROWING, updated.status());
    }

    @Test
    void readerCannotEditDueDate() {
        Book book = saveBook(1);
        BorrowResponse borrowed = approveBorrow(book, "reader-a");
        Instant originalDueAt = borrowRepository.findById(borrowed.id()).orElseThrow().getDueAt();

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> borrowService.updateDueDate(borrowed.id(), Instant.now().plus(Duration.ofDays(60)), false)
        );

        assertEquals(FORBIDDEN, exception.getStatusCode());
        assertEquals(originalDueAt, borrowRepository.findById(borrowed.id()).orElseThrow().getDueAt());
    }

    @Test
    void returnedRecordCannotHaveDueDateEdited() {
        Book book = saveBook(1);
        BorrowResponse borrowed = approveBorrow(book, "reader-a");
        borrowService.returnBook(borrowed.id(), "reader-a", false);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> borrowService.updateDueDate(borrowed.id(), Instant.now().plus(Duration.ofDays(60)), true)
        );

        assertEquals(CONFLICT, exception.getStatusCode());
    }

    @Test
    void dueDateMustBeInTheFuture() {
        Book book = saveBook(1);
        BorrowResponse borrowed = approveBorrow(book, "reader-a");

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> borrowService.updateDueDate(borrowed.id(), Instant.now().minusSeconds(1), true)
        );

        assertEquals(BAD_REQUEST, exception.getStatusCode());
    }

    private Book saveBook(int availableCopies) {
        return bookRepository.saveAndFlush(new Book(
                "测试书籍",
                "测试作者",
                "ISBN-TEST-001",
                new BigDecimal("39.90"),
                availableCopies
        ));
    }

    private BorrowResponse approveBorrow(Book book, String username) {
        BorrowApplicationResponse application = borrowService.requestBorrow(new BorrowRequest(book.getId()), username);
        borrowService.approveApplication(application.id(), "admin");
        return borrowService.findAll(username, false).get(0);
    }
}
