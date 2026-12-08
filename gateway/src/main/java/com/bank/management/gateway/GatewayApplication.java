package com.bank.management.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * api-gateway: the one door for browsers (DESIGN §3), port 8080. It checks the token, handles CORS
 * and passes the request to the right service. No business rules and no role checks: those stay in
 * the services, which check the token again themselves.
 */
@SpringBootApplication
public class GatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
