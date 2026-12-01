package com.example.bookmanagement.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbitmq.client.RabbitAmqpTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
@ConditionalOnProperty(name = "app.messaging.rabbitmq.enabled", havingValue = "true")
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxRepository outboxRepository;
    private final RabbitAmqpTemplate rabbitTemplate;

    public OutboxPublisher(OutboxRepository outboxRepository, RabbitAmqpTemplate rabbitTemplate) {
        this.outboxRepository = outboxRepository;
        this.rabbitTemplate = rabbitTemplate;
    }

    @Scheduled(fixedDelayString = "${app.messaging.outbox-poll-ms:3000}")
    public void publishPending() {
        for (OutboxEvent event : outboxRepository.findPending()) {
            try {
                rabbitTemplate.convertAndSend(
                        RabbitMessagingConfig.NOTIFICATION_QUEUE,
                        event.payload()
                ).join();
                outboxRepository.markPublished(event.id(), Instant.now());
            } catch (RuntimeException exception) {
                log.warn("RabbitMQ 暂不可用，事件保留在 outbox 等待重试，eventId={}", event.id(), exception);
                return;
            }
        }
    }
}
