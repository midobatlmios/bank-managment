package com.bank.management.auth.config;

import com.bank.management.common.web.messaging.MessagingConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * auth-service only <b>produces</b> events ({@code user.*}, DESIGN §11), so it declares the shared
 * exchanges and no queue.
 */
@Configuration(proxyBeanMethods = false)
@Import(MessagingConfiguration.class)
public class AuthMessagingConfiguration {
}
