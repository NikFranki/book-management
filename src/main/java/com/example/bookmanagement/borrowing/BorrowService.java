package com.example.bookmanagement.borrowing;

import com.example.bookmanagement.book.Book;
import com.example.bookmanagement.book.BookRepository;
import com.example.bookmanagement.book.PopularBooksCache;
import com.example.bookmanagement.notification.NotificationEvent;
import com.example.bookmanagement.notification.NotificationService;
import com.example.bookmanagement.notification.OutboxEvent;
import com.example.bookmanagement.notification.OutboxRepository;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class BorrowService {

    private static final Logger log = LoggerFactory.getLogger(BorrowService.class);

    private final BorrowRepository borrowRepository;
    private final BookRepository bookRepository;
    private final PopularBooksCache popularBooksCache;
    private final BorrowApplicationRepository applicationRepository;
    private final OutboxRepository outboxRepository;
    private final NotificationService notificationService;
    private final boolean rabbitMqEnabled;

    public BorrowService(BorrowRepository borrowRepository, BookRepository bookRepository,
                         PopularBooksCache popularBooksCache, BorrowApplicationRepository applicationRepository,
                         OutboxRepository outboxRepository, NotificationService notificationService,
                         @Value("${app.messaging.rabbitmq.enabled:false}") boolean rabbitMqEnabled) {
        this.borrowRepository = borrowRepository;
        this.bookRepository = bookRepository;
        this.popularBooksCache = popularBooksCache;
        this.applicationRepository = applicationRepository;
        this.outboxRepository = outboxRepository;
        this.notificationService = notificationService;
        this.rabbitMqEnabled = rabbitMqEnabled;
    }

    @Transactional(readOnly = true)
    public List<BorrowResponse> findAll(String username, boolean admin) {
        List<BorrowRecord> records = admin
                ? borrowRepository.findAllByOrderByBorrowedAtDesc()
                : borrowRepository.findAllByBorrowerNameOrderByBorrowedAtDesc(username);
        return records.stream()
                .map(BorrowResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<BorrowApplicationResponse> findApplications(String username, boolean admin) {
        return admin ? applicationRepository.findPending() : applicationRepository.findAllForReader(username);
    }

    @Transactional(readOnly = true)
    public long countPendingApplications() {
        return applicationRepository.countPending();
    }

    @Transactional
    public BorrowApplicationResponse requestBorrow(BorrowRequest request, String borrowerName) {
        Book book = bookRepository.findByIdForUpdate(request.bookId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "图书不存在"));

        if (book.getAvailableCopies() < 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "当前图书没有可借库存");
        }

        var existing = applicationRepository.findPendingForBookAndReader(book.getId(), borrowerName);
        if (existing.isPresent()) return existing.get();

        BorrowApplication application = new BorrowApplication();
        application.setBookId(book.getId());
        application.setBorrowerName(borrowerName);
        application.setRequestedAt(Instant.now());
        application.setStatus(BorrowRequestStatus.PENDING);
        applicationRepository.insert(application);
        publishEvent("BORROW_REQUESTED", application, book.getTitle());
        log.info("借阅申请已提交，bookId={}, requestId={}, borrower={}", book.getId(), application.getId(), borrowerName);
        return applicationRepository.findResponseById(application.getId()).orElseThrow();
    }

    @Transactional
    public BorrowApplicationResponse approveApplication(Long requestId, String adminName) {
        BorrowApplication application = findPendingApplication(requestId);
        Book book = bookRepository.findById(application.getBookId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "图书不存在"));

        int inventoryUpdated = bookRepository.decrementAvailableCopiesIfAvailable(book.getId());
        if (inventoryUpdated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "没有可借库存，补充库存后才能批准该申请");
        }
        book.setAvailableCopies(book.getAvailableCopies() - 1);

        Instant now = Instant.now();
        Instant dueAt = now.plus(Duration.ofDays(BorrowRecord.BORROW_PERIOD_DAYS));
        BorrowRecord record = borrowRepository.save(new BorrowRecord(book, application.getBorrowerName(), now, dueAt));
        decideApplication(application, BorrowRequestStatus.APPROVED, now, adminName);
        publishDecision("BORROW_APPROVED", application, book.getTitle());
        popularBooksCache.evictAfterCommit();
        log.info("借阅申请已批准，requestId={}, borrowRecordId={}", requestId, record.getId());
        return applicationRepository.findResponseById(requestId).orElseThrow();
    }

    @Transactional
    public BorrowApplicationResponse rejectApplication(Long requestId, String adminName) {
        BorrowApplication application = findPendingApplication(requestId);
        Book book = bookRepository.findById(application.getBookId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "图书不存在"));
        decideApplication(application, BorrowRequestStatus.REJECTED, Instant.now(), adminName);
        publishDecision("BORROW_REJECTED", application, book.getTitle());
        log.info("借阅申请已拒绝，requestId={}, admin={}", requestId, adminName);
        return applicationRepository.findResponseById(requestId).orElseThrow();
    }

    private BorrowApplication findPendingApplication(Long requestId) {
        BorrowApplication application = applicationRepository.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "借阅申请不存在"));
        if (application.getStatus() != BorrowRequestStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该申请已经处理");
        }
        return application;
    }

    private void decideApplication(BorrowApplication application, BorrowRequestStatus status, Instant at, String adminName) {
        int updated = applicationRepository.decide(application.getId(), status, at, adminName);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该申请已被其他管理员处理");
        }
    }

    private void publishDecision(String eventType, BorrowApplication application, String bookTitle) {
        publishEvent(eventType, application, bookTitle);
    }

    private void publishEvent(String eventType, BorrowApplication application, String bookTitle) {
        String eventId = UUID.randomUUID().toString();
        NotificationEvent event = new NotificationEvent(eventId, eventType, application.getBorrowerName(), bookTitle);
        if (!rabbitMqEnabled) {
            notificationService.createFromEvent(event);
            return;
        }
        outboxRepository.insert(new OutboxEvent(eventId, eventType, event.encode(), Instant.now()));
    }

    @Transactional
    public BorrowResponse returnBook(Long recordId, String username, boolean admin) {
        BorrowRecord record = borrowRepository.findById(recordId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "借阅记录不存在"));

        if (!admin && !Objects.equals(record.getBorrowerName(), username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只能归还自己的借阅记录");
        }

        if (record.getReturnedAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "这条借阅记录已经归还");
        }

        Instant returnedAt = Instant.now();
        int recordUpdated = borrowRepository.markReturnedIfActive(recordId, returnedAt);
        if (recordUpdated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "这条借阅记录已经归还");
        }

        Book book = record.getBook();
        int inventoryUpdated = bookRepository.incrementAvailableCopies(book.getId());
        if (inventoryUpdated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "图书不存在");
        }

        record.setReturnedAt(returnedAt);
        popularBooksCache.evictAfterCommit();
        log.info("还书成功，bookId={}, borrowRecordId={}", book.getId(), recordId);
        return BorrowResponse.from(record);
    }

    @Transactional
    public BorrowResponse updateDueDate(Long recordId, Instant dueAt, boolean admin) {
        if (!admin) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只有管理员可以调整应还日期");
        }

        BorrowRecord record = borrowRepository.findById(recordId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "借阅记录不存在"));

        if (record.getReturnedAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已归还的记录不能调整应还日期");
        }

        if (dueAt == null || !dueAt.isAfter(Instant.now()) || !dueAt.isAfter(record.getBorrowedAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "应还日期必须晚于当前时间和借出时间");
        }

        record.setDueAt(dueAt);
        return BorrowResponse.from(borrowRepository.save(record));
    }
}
