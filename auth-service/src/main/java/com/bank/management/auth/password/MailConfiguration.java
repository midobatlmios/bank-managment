package com.bank.management.auth.password;

import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Where reset emails are sent from: a small background pool, so {@code /auth/forgot-password}
 * answers without waiting for the mail server.
 *
 * <p>Why that matters for security: if the answer waited for SMTP, an existing email would answer
 * in about a second and an unknown one at once. The timing alone would tell anyone which emails
 * have an account, the very thing the "always the same answer" rule prevents.
 *
 * <p>In tests ({@code banking.mail.async=false}) the email is sent in the request thread, so a
 * test can check it right after the call, without waiting.
 */
@Configuration(proxyBeanMethods = false)
public class MailConfiguration {

    @Bean
    Executor resetMailExecutor(@Value("${banking.mail.async:true}") boolean async) {
        if (!async) {
            return Runnable::run;
        }
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("reset-mail-");
        executor.initialize();
        return executor;
    }
}
