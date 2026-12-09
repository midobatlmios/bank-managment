package com.bank.management.notification.config;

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
 * Scheduled jobs + ShedLock (DESIGN §5.6). Same setup as ledger-service and auth-service.
 *
 * <p><b>ShedLock</b>: before a job runs, the instance writes "locked until X" in the
 * {@code shedlock} table; another instance that finds the lock still valid skips that run. For the
 * email job this means two instances never send the same email at the same moment.
 *
 * <p>{@code usingDbTime()}: "locked until" uses MySQL's clock, so machines whose clocks differ a
 * little still agree. Only the <i>timer</i> is switched off in tests
 * ({@code banking.jobs.scheduling-enabled=false}): tests call the jobs themselves.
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
