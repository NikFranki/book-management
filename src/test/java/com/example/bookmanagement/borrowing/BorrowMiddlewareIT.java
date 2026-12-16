package com.example.bookmanagement.borrowing;

import com.example.bookmanagement.book.Book;
import com.example.bookmanagement.book.BookRepository;
import com.example.bookmanagement.book.BookService;
import com.example.bookmanagement.notification.NotificationRepository;
import com.example.bookmanagement.notification.OutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.HttpStatus.CONFLICT;

@Testcontainers
@DirtiesContext
@SpringBootTest(properties = {
        "RABBITMQ_ENABLED=true",
        "app.messaging.outbox-poll-ms=250",
        "spring.cache.type=redis",
        "logging.file.name="
})
class BorrowMiddlewareIT {
    private static final String DB_PASSWORD = UUID.randomUUID().toString();
    private static final String MQ_PASSWORD = UUID.randomUUID().toString();

    @Container
    static final GenericContainer<?> postgres = new GenericContainer<>("postgres:17-alpine")
            .withEnv("POSTGRES_USER", "library")
            .withEnv("POSTGRES_PASSWORD", DB_PASSWORD)
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*", 2));

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Container
    static final GenericContainer<?> rabbit = new GenericContainer<>("rabbitmq:4-alpine")
            .withEnv("RABBITMQ_DEFAULT_USER", "library")
            .withEnv("RABBITMQ_DEFAULT_PASS", MQ_PASSWORD)
            .withExposedPorts(5672)
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    @DynamicPropertySource
    static void endpoints(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> "jdbc:postgresql://" + postgres.getHost()
                + ":" + postgres.getMappedPort(5432) + "/library");
        properties.add("spring.datasource.username", () -> "library");
        properties.add("spring.datasource.password", () -> DB_PASSWORD);
        properties.add("spring.data.redis.url", () -> "redis://" + redis.getHost() + ":" + redis.getMappedPort(6379));
        properties.add("RABBITMQ_URL", () -> "amqp://library:" + MQ_PASSWORD + "@"
                + rabbit.getHost() + ":" + rabbit.getMappedPort(5672));
    }

    @Autowired private BorrowService borrowing;
    @Autowired private BookRepository books;
    @Autowired private BookService catalog;
    @Autowired private StringRedisTemplate cache;
    @Autowired private NotificationRepository notifications;
    @Autowired private OutboxRepository outbox;

    private Book saveBook(String isbn) {
        return books.saveAndFlush(new Book("测试书籍", "作者", isbn, BigDecimal.TEN, 1));
    }

    @Test
    void postgresAllowsOnlyOneApprovalForLastCopy() throws Exception {
        var book = saveBook("PG-001");
        var request = new BorrowRequest(book.getId());
        var first = borrowing.requestBorrow(request, "reader-a");
        var second = borrowing.requestBorrow(request, "reader-b");
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> approve(first.id(), start));
            var b = pool.submit(() -> approve(second.id(), start));
            assertNotEquals(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
        assertEquals(0, books.findById(book.getId()).orElseThrow().getAvailableCopies());
        assertEquals(1, borrowing.findAll("admin", true).stream()
                .filter(record -> record.bookId().equals(book.getId())).count());
        assertEquals(1, borrowing.findApplications("admin", true).stream()
                .filter(application -> application.bookId().equals(book.getId())).count());
    }

    private boolean approve(Long id, CyclicBarrier start) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            assertEquals(BorrowRequestStatus.APPROVED, borrowing.approveApplication(id, "admin").status());
            return true;
        } catch (ResponseStatusException e) {
            assertEquals(CONFLICT, e.getStatusCode());
            return false;
        }
    }

    @Test
    void redisPopularListIsInvalidatedOnApprovalAndReturn() {
        var book = saveBook("CACHE-001");
        var request = borrowing.requestBorrow(new BorrowRequest(book.getId()), "cache-reader");
        String key = "popularBooks::top10";
        assertTrue(catalog.findPopular().stream().noneMatch(item -> item.id().equals(book.getId())));
        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertTrue(cache.getExpire(key) > 0));

        borrowing.approveApplication(request.id(), "admin");
        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertFalse(cache.hasKey(key)));
        var popular = catalog.findPopular();
        assertEquals(0, popular.stream().filter(item -> item.id().equals(book.getId()))
                .findFirst().orElseThrow().availableCopies());
        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertTrue(cache.hasKey(key)));
        assertEquals(popular, catalog.findPopular());

        var record = borrowing.findAll("cache-reader", false).getFirst();
        borrowing.returnBook(record.id(), "cache-reader", false);
        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertFalse(cache.hasKey(key)));
        assertEquals(1, catalog.findPopular().stream().filter(item -> item.id().equals(book.getId()))
                .findFirst().orElseThrow().availableCopies());
    }

    @Test
    void rabbitDeliversRequestAndDecisionFromOutbox() {
        var book = saveBook("MQ-001");
        var request = borrowing.requestBorrow(new BorrowRequest(book.getId()), "mq-reader");
        borrowing.rejectApplication(request.id(), "admin");

        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            var inbox = notifications.findAllForUser("mq-reader");
            assertEquals(2, inbox.size());
            assertTrue(inbox.stream().anyMatch(item -> item.title().equals("借阅申请已提交")));
            assertTrue(inbox.stream().anyMatch(item -> item.title().equals("借阅申请未通过")));
            assertTrue(outbox.findPending().isEmpty());
        });
    }
}
