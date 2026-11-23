package com.bank.management.ledger.directory;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile({"dev", "test"})
public class DevTestUserDirectoryConfiguration {
    @Bean
    UserDirectoryClient devTestUserDirectoryClient() {
        return new DevTestUserDirectoryClient();
    }
}
