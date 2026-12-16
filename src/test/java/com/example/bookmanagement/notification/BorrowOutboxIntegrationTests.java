package com.example.bookmanagement.notification;

import com.example.bookmanagement.book.Book;
import com.example.bookmanagement.book.BookRepository;
import com.example.bookmanagement.book.PopularBooksCache;
import com.example.bookmanagement.borrowing.BorrowApplicationRepository;
import com.example.bookmanagement.borrowing.BorrowRepository;
import com.example.bookmanagement.borrowing.BorrowRequest;
import com.example.bookmanagement.borrowing.BorrowRequestStatus;
import com.example.bookmanagement.borrowing.BorrowService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbitmq.client.RabbitAmqpTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:borrow-outbox-tests;DB_CLOSE_DELAY=-1",
        "spring.cache.type=simple",
        "app.messaging.rabbitmq.enabled=true",
        "spring.autoconfigure.exclude=org.springframework.boot.amqp.rabbitmq.autoconfigure.AmqpRabbitAutoConfiguration",
        "logging.file.name="
})
class BorrowOutboxIntegrationTests {

    // Keep the real outbox SQL, but control polling explicitly and never connect to a broker.
    @MockitoBean private RabbitNotificationListener listener;
    @MockitoBean private OutboxPublisher scheduledPublisher;
    @MockitoBean private RabbitAmqpTemplate rabbit;

    @Autowired private BorrowService borrowing;
    @Autowired private BookRepository books;
    @Autowired private BorrowApplicationRepository applications;
    @Autowired private BorrowRepository records;
    @Autowired private OutboxRepository outbox;
    @Autowired private NotificationService notifications;
    @Autowired private NotificationRepository inbox;
    @Autowired private TransactionTemplate transactions;
    @Autowired private CacheManager caches;

    private Book book;
    private Cache popular;

    @BeforeEach
    void setUp() {
        inbox.deleteAll();
        outbox.deleteAll();
        applications.deleteAll();
        records.deleteAll();
        books.deleteAll();
        popular = caches.getCache(PopularBooksCache.CACHE_NAME);
        popular.clear();
        book = books.saveAndFlush(new Book("测试书籍", "作者", "OUTBOX-001", BigDecimal.TEN, 1));
    }

    @Test
    void approvalRollbackRestoresInventoryAndDiscardsDecisionEventWithoutEvictingCache() {
        var request = borrowing.requestBorrow(new BorrowRequest(book.getId()), "reader");
        var original = outbox.findPending();
        assertEquals(1, original.size());
        assertEquals("BORROW_REQUESTED", original.getFirst().eventType());
        popular.put("top10", List.of());

        transactions.executeWithoutResult(status -> {
            borrowing.approveApplication(request.id(), "admin");
            assertEquals(2, outbox.findPending().size());
            assertEquals(1, records.count());
            assertEquals(0, books.findById(book.getId()).orElseThrow().getAvailableCopies());
            assertNotNull(popular.get("top10"));
            status.setRollbackOnly();
        });

        assertEquals(original, outbox.findPending());
        assertEquals(0, records.count());
        assertEquals(1, books.findById(book.getId()).orElseThrow().getAvailableCopies());
        assertEquals(BorrowRequestStatus.PENDING, applications.findResponseById(request.id()).orElseThrow().status());
        assertNotNull(popular.get("top10"));

        borrowing.approveApplication(request.id(), "admin");
        assertNull(popular.get("top10"));
        assertEquals(1, outbox.findPending().stream()
                .filter(event -> event.eventType().equals("BORROW_APPROVED")).count());
    }

    @Test
    void failedSendKeepsCommittedRequestAndRetryDeliversOnlyOneNotification() {
        var request = borrowing.requestBorrow(new BorrowRequest(book.getId()), "reader");
        var event = outbox.findPending().getFirst();
        var publisher = new OutboxPublisher(outbox, rabbit);
        when(rabbit.convertAndSend(RabbitMessagingConfig.NOTIFICATION_QUEUE, event.payload()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker offline")))
                .thenReturn(CompletableFuture.completedFuture(true));

        publisher.publishPending();
        assertEquals(request.id(), applications.findPending().getFirst().id());
        assertEquals(List.of(event), outbox.findPending());
        assertTrue(inbox.findAllForUser("reader").isEmpty());

        publisher.publishPending();
        assertTrue(outbox.findPending().isEmpty());
        publisher.publishPending();
        verify(rabbit, times(2)).convertAndSend(RabbitMessagingConfig.NOTIFICATION_QUEUE, event.payload());

        var message = NotificationEvent.decode(event.payload());
        assertEquals(new NotificationEvent(event.id(), "BORROW_REQUESTED", "reader", book.getTitle()), message);
        notifications.createFromEvent(message);
        notifications.createFromEvent(message);
        assertEquals(1, inbox.findAllForUser("reader").size());
        assertTrue(inbox.existsByEventId(event.id()));
    }
}
