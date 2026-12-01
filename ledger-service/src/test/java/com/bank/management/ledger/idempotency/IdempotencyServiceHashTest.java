package com.bank.management.ledger.idempotency;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.mockito.Mockito;
import tools.jackson.databind.json.JsonMapper;

class IdempotencyServiceHashTest {
    private final IdempotencyService idempotencyService = new IdempotencyService(
            Mockito.mock(JdbcTemplate.class),
            JsonMapper.builder().build(),
            java.time.Clock.systemUTC());

    @Test
    void canonicalHashIgnoresObjectPropertyOrderAndDecimalScale() {
        Map<String, Object> firstNested = new LinkedHashMap<>();
        firstNested.put("b", new BigDecimal("10.00"));
        firstNested.put("a", "value");
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("nested", firstNested);
        first.put("items", List.of("one", "two"));

        Map<String, Object> secondNested = new LinkedHashMap<>();
        secondNested.put("a", "value");
        secondNested.put("b", new BigDecimal("10.0"));
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("items", List.of("one", "two"));
        second.put("nested", secondNested);

        assertEquals(
                idempotencyService.hashRequest(first),
                idempotencyService.hashRequest(second));
    }

    @Test
    void canonicalHashPreservesArrayOrder() {
        assertNotEquals(
                idempotencyService.hashRequest(Map.of("items", List.of("one", "two"))),
                idempotencyService.hashRequest(Map.of("items", List.of("two", "one"))));
    }
}
