package com.bank.management.common.web.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

/**
 * Creates the exchanges and queues when the service starts.
 *
 * <p>Why it is needed: Spring declares them when the <i>first connection</i> to RabbitMQ opens, and
 * it only connects when something publishes or listens. Without this, a service that has just
 * started would have no queue yet, and RabbitMQ silently drops an event that no queue wants.
 *
 * <p><b>RabbitMQ down is not a reason to stop.</b> Events wait in the outbox table (DESIGN §5.4), so
 * the bank keeps working. We only log a warning: Spring declares everything again on each new
 * connection, so the queues appear as soon as the service manages to connect.
 */
public class TopologyInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(TopologyInitializer.class);

    private final AmqpAdmin amqpAdmin;

    public TopologyInitializer(AmqpAdmin amqpAdmin) {
        this.amqpAdmin = amqpAdmin;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            amqpAdmin.initialize();
            log.info("RabbitMQ exchanges and queues are declared");
        } catch (AmqpException exception) {
            log.warn("RabbitMQ exchanges and queues could not be declared; the service starts anyway: {}",
                    exception.getMessage());
        }
    }
}
