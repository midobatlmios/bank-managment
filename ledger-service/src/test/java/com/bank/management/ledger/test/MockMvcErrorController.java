package com.bank.management.ledger.test;

import com.bank.management.common.core.error.NotFoundException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MockMvcErrorController {
    @GetMapping("/test/error")
    public void notFound() {
        throw new NotFoundException("Test resource was not found");
    }
}
