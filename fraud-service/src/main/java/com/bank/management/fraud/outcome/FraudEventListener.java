package com.bank.management.fraud.outcome;

import com.bank.management.common.web.messaging.IdempotentConsumer;
import com.bank.management.fraud.config.FraudMessagingConfiguration;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Reads {@code fraud.events}. Each event is handled once ({@link IdempotentConsumer}: a redelivered
 * copy is skipped), and a failing one is retried 3 times, then parked in {@code fraud.events.dlq}
 * (DESIGN §5.5, §11).
 *
 * <p>Today every event on this queue is a transfer outcome. Task 5.10 adds a second job for
 * {@code transfer.completed} (the asynchronous review); it will join this same transaction.
 */
@Component
public class FraudEventListener {
    private final IdempotentConsumer idempotentConsumer;
    private final TransferOutcomeHandler outcomes;

    public FraudEventListener(IdempotentConsumer idempotentConsumer, TransferOutcomeHandler outcomes) {
        this.idempotentConsumer = idempotentConsumer;
        this.outcomes = outcomes;
    }

    @RabbitListener(queues = FraudMessagingConfiguration.QUEUE)
    public void receive(Message message) {
        idempotentConsumer.process(FraudMessagingConfiguration.CONSUMER, message, outcomes::handle);
    }
}
