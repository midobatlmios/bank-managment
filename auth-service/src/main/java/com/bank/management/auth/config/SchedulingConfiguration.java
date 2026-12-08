package com.bank.management.auth.config;

import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Scheduled jobs + ShedLock (DESIGN §5.6). Same setup as ledger-service.
 *
 * <p>auth-service has no job yet: the outbox publisher and token cleanup come in later tasks.
 * The lock provider is wired now, with the {@code shedlock} table, so the cleanup only needs
 * {@code @Scheduled} + {@code @SchedulerLock}. (The publisher uses row locks instead, §5.4.)
 *
 * <p><b>ShedLock</b> makes sure a job runs on only one instance at a time: before running, the
 * instance writes "locked until X" in the {@code shedlock} table; another instance that finds
 * the lock still valid skips that run. We run one instance today (§19), but the jobs are
 * already safe for two.
 *
 * <p>{@code usingDbTime()}: "locked until" is computed with MySQL's clock, not each machine's
 * clock, so instances whose clocks differ by a few seconds still agree.
 *
 * <p>{@code @EnableSchedulerLock} is always on, so the lock also applies when a test calls a
 * job method directly. Only the <i>timer</i> ({@code @EnableScheduling}) is switched off in tests,
 * by {@code banking.jobs.scheduling-enabled=false}: a job firing in the middle of a test would
 * change data under its feet.
 */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
public class SchedulingConfiguration {

    @Bean
    public LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "banking.jobs.scheduling-enabled", havingValue = "true", matchIfMissing = true)
    static class TimerConfiguration {
    }
}
