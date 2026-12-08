package com.bank.management.notification;

import com.bank.management.common.web.error.GlobalExceptionHandler;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/**
 * notification-service: in-app notifications, emails, preferences and the live stream (DESIGN §10).
 * Port 8084, schema notification_db.
 *
 * <p>It only <b>listens</b>: it learns everything from events and asks no other service anything. So it
 * has no outbox (it produces no events), and if it is down, money still moves; its messages wait in
 * RabbitMQ.
 */
@SpringBootApplication
@Import({GlobalExceptionHandler.class, CorrelationIdFilter.class})
public class NotificationServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(NotificationServiceApplication.class, args);
    }
}
