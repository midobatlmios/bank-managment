package com.bank.management.ledger.fraud;

import com.bank.management.common.web.messaging.IdempotentConsumer;
import com.bank.management.ledger.config.LedgerMessagingConfiguration;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Reads {@code ledger.events}: fraud-service's {@code fraud.alert.raised} and {@code fraud.alert.resolved}
 * (DESIGN §8.9). Each event is handled once ({@link IdempotentConsumer}: a redelivered copy is
 * skipped), and a failing one is retried 3 times, then parked in {@code ledger.events.dlq} (§5.5).
 */
@Component
public class FraudAlertEventListener {
    private final IdempotentConsumer idempotentConsumer;
    private final FraudAlertEventHandler handler;

    public FraudAlertEventListener(IdempotentConsumer idempotentConsumer, FraudAlertEventHandler handler) {
        this.idempotentConsumer = idempotentConsumer;
        this.handler = handler;
    }

    @RabbitListener(queues = LedgerMessagingConfiguration.QUEUE)
    public void receive(Message message) {
        idempotentConsumer.process(LedgerMessagingConfiguration.CONSUMER, message, handler::handle);
    }
}
