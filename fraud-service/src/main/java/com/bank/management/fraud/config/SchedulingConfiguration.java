package com.bank.management.fraud.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The timer for {@code @Scheduled} methods (DESIGN §5.6). Today the only one is the outbox
 * publisher, every second.
 *
 * <p>No ShedLock here, unlike the other services: the publisher doesn't need it ({@code SKIP LOCKED}
 * already keeps two instances apart, §5.4) and fraud has no other job. Add it with the first job that
 * must run on one instance only.
 *
 * <p>Off in tests ({@code banking.jobs.scheduling-enabled=false}): a timer firing in the middle of a
 * test would change its data.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "banking.jobs.scheduling-enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfiguration {
}
