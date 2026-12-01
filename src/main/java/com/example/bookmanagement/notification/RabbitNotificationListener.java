package com.example.bookmanagement.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.rabbitmq.client.amqp.Connection;
import com.rabbitmq.client.amqp.Consumer;
import org.springframework.amqp.rabbitmq.client.AmqpConnectionFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "app.messaging.rabbitmq.enabled", havingValue = "true")
public class RabbitNotificationListener implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(RabbitNotificationListener.class);

    private final NotificationService notificationService;
    private final AmqpConnectionFactory connectionFactory;
    private volatile boolean running;
    private volatile boolean stopped;
    private Connection connection;
    private Consumer consumer;
    private final ScheduledExecutorService retryExecutor = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "rabbit-notification-listener");
        thread.setDaemon(true);
        return thread;
    });

    public RabbitNotificationListener(NotificationService notificationService, AmqpConnectionFactory connectionFactory) {
        this.notificationService = notificationService;
        this.connectionFactory = connectionFactory;
    }

    @Override
    public synchronized void start() {
        if (running || stopped) return;
        connect();
    }

    private synchronized void connect() {
        if (stopped || running) return;
        try {
            connection = connectionFactory.getConnection();
            consumer = connection.consumerBuilder()
                    .queue(RabbitMessagingConfig.NOTIFICATION_QUEUE)
                    .messageHandler((context, message) -> {
                        try {
                            NotificationEvent event = NotificationEvent.decode(new String(message.body(), java.nio.charset.StandardCharsets.UTF_8));
                            notificationService.createFromEvent(event);
                            context.accept();
                            log.info("站内通知已处理，eventId={}", event.eventId());
                        } catch (RuntimeException exception) {
                            context.requeue();
                            log.error("处理站内通知失败，消息已重新入队", exception);
                        }
                    })
                    .build();
            running = true;
            log.info("RabbitMQ 通知消费者已启动");
        } catch (RuntimeException exception) {
            closeResources();
            log.warn("RabbitMQ 当前不可用，10 秒后重试连接", exception);
            if (!stopped) retryExecutor.schedule(this::connect, 10, TimeUnit.SECONDS);
        }
    }

    @Override
    public synchronized void stop() {
        stopped = true;
        running = false;
        retryExecutor.shutdownNow();
        closeResources();
    }

    private void closeResources() {
        if (consumer != null) consumer.close();
        if (connection != null) connection.close();
        consumer = null;
        connection = null;
    }

    @Override public boolean isRunning() { return running; }
    @Override public boolean isAutoStartup() { return true; }
}
