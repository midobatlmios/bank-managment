package com.bank.management.common.web.messaging;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.net.ConnectException;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.AmqpAdmin;

class TopologyInitializerTest {
    private final AmqpAdmin amqpAdmin = mock(AmqpAdmin.class);

    /** Events wait in the outbox, so a service must start even when RabbitMQ is down. */
    @Test
    void serviceStartsWhenRabbitMqIsDown() {
        doThrow(new AmqpConnectException(new ConnectException("Connection refused")))
                .when(amqpAdmin).initialize();

        assertThatCode(() -> new TopologyInitializer(amqpAdmin).run(null)).doesNotThrowAnyException();
        verify(amqpAdmin).initialize();
    }
}
