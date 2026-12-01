package com.example.bookmanagement.notification;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
public class NotificationService {
    private final NotificationRepository notificationRepository;

    public NotificationService(NotificationRepository notificationRepository) {
        this.notificationRepository = notificationRepository;
    }

    @Transactional
    public List<NotificationResponse> findAllForUser(String username) {
        notificationRepository.markAllReadForUser(username, Instant.now());
        return notificationRepository.findAllForUser(username);
    }

    @Transactional
    public void createFromEvent(NotificationEvent event) {
        if (notificationRepository.existsByEventId(event.eventId())) return;

        String title;
        String message;
        switch (event.eventType()) {
            case "BORROW_REQUESTED" -> {
                title = "借阅申请已提交";
                message = "《" + event.bookTitle() + "》的借阅申请已提交，等待管理员审批。";
            }
            case "BORROW_APPROVED" -> {
                title = "借阅申请已通过";
                message = "《" + event.bookTitle() + "》已批准借阅，请按时归还。";
            }
            case "BORROW_REJECTED" -> {
                title = "借阅申请未通过";
                message = "《" + event.bookTitle() + "》的借阅申请未获批准。";
            }
            default -> throw new IllegalArgumentException("Unsupported notification event type: " + event.eventType());
        }
        notificationRepository.insert(event.eventId(), event.recipient(), title, message, Instant.now());
    }
}
