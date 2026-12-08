package com.bank.management.gateway;

import com.bank.management.common.core.error.ApiErrorResponse;
import com.bank.management.common.core.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

/** Writes the standard error body (DESIGN §12), so the client can't tell who answered: gateway or service. */
@Component
class ErrorResponses {
    private final ObjectMapper objectMapper;

    ErrorResponses(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    Mono<Void> write(ServerWebExchange exchange, ErrorCode code, String message) {
        ServerHttpResponse response = exchange.getResponse();
        return Mono.defer(() -> {
            ApiErrorResponse body = new ApiErrorResponse(code.name(), message, Instant.now(),
                    exchange.getRequest().getPath().value(), CorrelationIdWebFilter.idOf(exchange), List.of());
            response.setStatusCode(HttpStatusCode.valueOf(code.httpStatus()));
            response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
            DataBuffer buffer = response.bufferFactory().wrap(objectMapper.writeValueAsBytes(body));
            return response.writeWith(Mono.just(buffer));
        });
    }
}
